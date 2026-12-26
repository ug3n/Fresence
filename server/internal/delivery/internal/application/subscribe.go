package application

import (
	"bytes"
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"maps"
	"slices"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/otel/codes"
	"go.opentelemetry.io/otel/trace"
	"golang.org/x/time/rate"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/timestamppb"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	defaultHeartbeat = 25 * time.Second
	defaultSweep     = time.Second
	// Over two heartbeats, so one lost answer does not end the stream.
	defaultSilence = 60 * time.Second
	// presenceTimeout bounds presence work that no request is waiting on.
	presenceTimeout = 5 * time.Second
)

// Tuning changes the timers of the stream; the zero value is the production setting.
type Tuning struct {
	Heartbeat time.Duration
	Sweep     time.Duration
	// PresencePush bounds the reads of one presence push.
	PresencePush time.Duration
	// Silence is how long a stream lasts without a SetPresence of its device.
	Silence time.Duration
}

func (t Tuning) withDefaults() Tuning {
	if t.Heartbeat <= 0 {
		t.Heartbeat = defaultHeartbeat
	}
	if t.Silence <= 0 {
		t.Silence = defaultSilence
	}
	if t.Sweep <= 0 {
		t.Sweep = defaultSweep
	}
	if t.PresencePush <= 0 {
		t.PresencePush = presenceTimeout
	}
	return t
}

func NewHub(registry *prometheus.Registry, wire Wire, devices Devices, rooms Rooms, chains ChainHeads, pres *Presence, clock platform.Clock, log *slog.Logger, tuning Tuning) *Hub {
	h := &Hub{
		wire: wire, devices: devices, rooms: rooms, chains: chains, pres: pres, clock: clock, log: log, tuning: tuning.withDefaults(),
		opens: platform.NewKeyedLimiter(clock, rate.Every(streamOpenEvery), streamOpenBurst),
		subs:  map[string]*subscription{}, streams: map[*Stream]struct{}{},
		byRoom: map[string]map[*Stream]struct{}{}, byAccount: map[string]map[*Stream]struct{}{}, byDevice: map[string]map[*Stream]struct{}{},
		pushing: map[string]bool{}, pushAgain: map[string]bool{},
	}
	h.metrics = newStreamMetrics(registry, h.openStreams)
	pres.onChange = h.schedulePresence
	wire.OnLost(func() { h.CloseAll(ErrBusLost) })
	return h
}

// Start follows the presence bucket until ctx ends.
func (h *Hub) Start(ctx context.Context) error { return h.pres.Start(ctx, h.tuning.Sweep) }

func presenceMessage(account []byte, v PresenceView) *deliveryv1.SubscribeResponse {
	p := &deliveryv1.Presence{AccountId: account, Online: v.Online, Version: v.Version}
	if !v.LastSeen.IsZero() {
		p.LastSeen = timestamppb.New(v.LastSeen)
	}
	return &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_Presence{Presence: p}}
}

func ownPresenceMessage(account []byte, v PresenceView, devices []DevicePresence) *deliveryv1.SubscribeResponse {
	msg := presenceMessage(account, v)
	for _, d := range devices {
		wire := &deliveryv1.DevicePresence{DeviceId: d.Device, Online: d.Online}
		if !d.LastSeen.IsZero() {
			wire.LastSeen = timestamppb.New(d.LastSeen)
		}
		msg.GetPresence().Devices = append(msg.GetPresence().Devices, wire)
	}
	return msg
}

func chainMessage(account []byte, seq uint64) *deliveryv1.SubscribeResponse {
	return &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_ChainNotice{ChainNotice: &deliveryv1.ChainNotice{AccountId: account, Seq: seq}}}
}

func groupLogMessage(group []byte, seq uint64) *deliveryv1.SubscribeResponse {
	return &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_GroupLog{GroupLog: &deliveryv1.GroupLogItem{GroupId: group, Seq: seq}}}
}

type session struct {
	hub      *Hub
	s        *Stream
	send     func(*deliveryv1.SubscribeResponse) error
	state    PresenceState
	expires  time.Time
	chains   map[string]uint64
	present  map[string]uint64
	attached bool
	writes   uint64
}

// Run serves one Subscribe call until the client goes away or the stream is closed.
func (h *Hub) Run(ctx context.Context, from Principal, req *deliveryv1.SubscribeRequest, send func(*deliveryv1.SubscribeResponse) error) error {
	if wait := h.opens.Take(string(from.Device)); wait > 0 {
		return RateLimitedError{Reason: errorsv1.ErrorReason_ERROR_REASON_STREAM_RATE_LIMITED, RetryAfter: wait}
	}
	s, err := h.register(from.Account, from.Device)
	if err != nil {
		return err
	}
	defer h.unregister(s, true)
	// The token was checked before the request body arrived. This check follows the subscription to the account
	// notices, so a revocation is either seen here or ends the stream.
	if err := h.checkDevice(ctx, from); err != nil {
		return err
	}
	x := &session{hub: h, s: s, expires: from.Expires, chains: map[string]uint64{}, present: map[string]uint64{}, state: PresenceState{Present: req.GetPresent()}}
	x.send = func(msg *deliveryv1.SubscribeResponse) error {
		if err := send(msg); err != nil {
			return err
		}
		x.writes++
		return nil
	}
	defer x.leavePresence(ctx)
	if err := x.start(ctx); err != nil {
		return err
	}
	return x.serve(ctx)
}

// serve sends what the stream is told until it ends.
func (x *session) serve(ctx context.Context) error {
	h, s := x.hub, x.s
	tick := time.NewTicker(h.tuning.Heartbeat)
	defer tick.Stop()
	// A peer that lost the network takes writes without an error, so only its own calls show that it is there.
	silence := time.NewTimer(h.tuning.Silence)
	defer silence.Stop()
	for {
		select {
		case <-s.closed:
			return s.err
		default:
		}
		select {
		case <-ctx.Done():
			return fmt.Errorf("stream ended: %w", ctx.Err())
		case <-s.closed:
			return s.err
		case <-s.heard:
			silence.Reset(h.tuning.Silence)
		case <-silence.C:
			return ErrSilent
		case <-tick.C:
			if err := x.heartbeat(ctx); err != nil {
				return err
			}
		case <-s.queue.ready:
			if err := x.drain(ctx); err != nil {
				return err
			}
		}
	}
}

func (h *Hub) checkDevice(ctx context.Context, from Principal) error {
	_, active, err := h.devices.DeviceActive(ctx, from.Account, from.Device)
	if err != nil {
		return fmt.Errorf("check the device: %w", err)
	}
	if !active {
		return ErrAccessRevoked
	}
	return nil
}

func (x *session) drain(ctx context.Context) error {
	for {
		select {
		case <-x.s.closed:
			return x.s.err
		default:
		}
		it, ok := x.s.queue.pop()
		if !ok {
			return nil
		}
		if err := x.push(ctx, it); err != nil {
			return err
		}
	}
}

func (x *session) leavePresence(ctx context.Context) {
	if !x.attached {
		return
	}
	ctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), presenceTimeout)
	defer cancel()
	// Before the key is dropped: the push that follows the drop reads it.
	if !x.s.accessLost() {
		if err := x.hub.pres.SeeDevice(ctx, x.s.Account, x.s.Device); err != nil {
			x.hub.log.WarnContext(ctx, "delivery_last_seen_touch_failed", "device", hex.EncodeToString(x.s.Device), "error", err.Error())
		}
	}
	if err := x.hub.pres.Remove(ctx, x.s.Account, x.s.Device, !x.s.accountClosed()); err != nil {
		x.hub.log.WarnContext(ctx, "delivery_presence_remove_failed", "device", hex.EncodeToString(x.s.Device), "error", err.Error())
	}
}

func (x *session) start(ctx context.Context) error {
	h, s := x.hub, x.s
	groups, err := h.rooms.RoomIDs(ctx, s.Account)
	if err != nil {
		return fmt.Errorf("list rooms: %w", err)
	}
	if err := s.addRooms(groups...); err != nil {
		return fmt.Errorf("subscribe to the rooms: %w", err)
	}
	x.attached = true
	if err := h.pres.Attach(ctx, s.Account, s.Device, x.state); err != nil {
		return fmt.Errorf("publish presence: %w", err)
	}
	h.replaceOlder(s)
	for _, g := range groups {
		if err := x.send(groupLogMessage(g, 0)); err != nil {
			return fmt.Errorf("send group log item: %w", err)
		}
	}
	members, err := h.rooms.Peers(ctx, s.Account)
	if err != nil {
		return fmt.Errorf("list peers: %w", err)
	}
	peers := map[string][]byte{string(s.Account): s.Account}
	for _, a := range members {
		peers[string(a)] = a
	}
	if err := x.sendPeers(ctx, slices.Collect(maps.Values(peers))); err != nil {
		return err
	}
	return x.sendHeartbeat()
}

func (x *session) sendHeartbeat() error {
	hb := &deliveryv1.Heartbeat{ServerTime: timestamppb.New(x.hub.clock.Now())}
	if err := x.send(&deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_Heartbeat{Heartbeat: hb}}); err != nil {
		return fmt.Errorf("send heartbeat: %w", err)
	}
	return nil
}

func (x *session) sendPeers(ctx context.Context, accounts [][]byte) error {
	heads, err := x.hub.chains.ChainHeads(ctx, accounts)
	if err != nil {
		return fmt.Errorf("read chain heads: %w", err)
	}
	for _, a := range accounts {
		head, ok := heads[string(a)]
		if have, seen := x.chains[string(a)]; !ok || seen && have >= head {
			continue
		}
		if err := x.send(chainMessage(a, head)); err != nil {
			return fmt.Errorf("send chain notice: %w", err)
		}
		x.chains[string(a)] = head
	}
	views, err := x.hub.pres.Snapshot(ctx, accounts)
	if err != nil {
		return err
	}
	for _, a := range accounts {
		msg := presenceMessage(a, views[string(a)])
		if bytes.Equal(a, x.s.Account) {
			devices, err := x.hub.pres.Devices(ctx, a)
			if err != nil {
				return fmt.Errorf("list own devices: %w", err)
			}
			msg = ownPresenceMessage(a, views[string(a)], devices)
		}
		if err := x.send(msg); err != nil {
			return fmt.Errorf("send presence: %w", err)
		}
		x.present[string(a)] = views[string(a)].Version
	}
	return nil
}

func (x *session) heartbeat(ctx context.Context) error {
	h, s := x.hub, x.s
	if !h.clock.Now().Before(x.expires) {
		return ErrSessionExpired
	}
	if st, ok := h.pres.State(s.Account, s.Device); ok {
		x.state = st
	}
	if err := h.pres.Refresh(ctx, s.Account, s.Device, x.state); err != nil {
		h.log.WarnContext(ctx, "delivery_presence_refresh_failed", "device", hex.EncodeToString(s.Device), "error", err.Error())
	}
	return x.sendHeartbeat()
}

func (x *session) push(ctx context.Context, it item) error {
	writesBefore := x.writes
	if err := x.handleTraced(ctx, it); err != nil {
		return err
	}
	x.observeLag(it, writesBefore)
	return nil
}

func (x *session) handleTraced(ctx context.Context, it item) error {
	if !it.trace.IsValid() {
		return x.handle(ctx, it)
	}
	ctx, span := platform.StartRemoteChild(ctx, it.trace, "delivery.push", trace.WithSpanKind(trace.SpanKindProducer))
	defer span.End()
	err := x.handle(ctx, it)
	if err != nil {
		span.RecordError(err)
		span.SetStatus(codes.Error, "push failed")
	}
	return err
}

func (x *session) observeLag(it item, writesBefore uint64) {
	kind := it.lagKind()
	if it.committed.IsZero() || x.writes == writesBefore || kind == "" {
		return
	}
	x.hub.metrics.lag.WithLabelValues(kind).Observe(max(0, x.hub.clock.Now().Sub(it.committed).Seconds()))
}

func (x *session) handle(ctx context.Context, it item) error {
	switch it.kind {
	case itemGroupLog:
		if !x.s.hasRoom(it.room) {
			return nil
		}
		if err := x.send(it.msg); err != nil {
			return fmt.Errorf("send group log item: %w", err)
		}
	case itemChain:
		if have, ok := x.chains[string(it.account)]; ok && it.seq <= have {
			return nil
		}
		if err := x.send(it.msg); err != nil {
			return fmt.Errorf("send chain notice: %w", err)
		}
		x.chains[string(it.account)] = it.seq
	case itemPresence:
		if it.seq < x.present[string(it.account)] {
			return nil
		}
		if err := x.send(it.msg); err != nil {
			return fmt.Errorf("send presence: %w", err)
		}
		x.present[string(it.account)] = it.seq
	case itemMembership:
		return x.handleMembership(ctx, it)
	case itemJoinRequest:
		if err := x.send(it.msg); err != nil {
			return fmt.Errorf("send join request item: %w", err)
		}
	case itemWelcome:
		return x.handleWelcome(it)
	}
	return nil
}

func (x *session) handleWelcome(it item) error {
	if x.s.hasRoom(it.room) {
		return nil
	}
	if err := x.send(it.msg); err != nil {
		return fmt.Errorf("send welcome item: %w", err)
	}
	return nil
}

// handleMembership follows the routing of the account: a group it joins is fetched and its members shown, a group
// it leaves gets one last item so the device reads the commit that removed it, and no more after that.
func (x *session) handleMembership(ctx context.Context, it item) error {
	if x.s.hasRoom(it.room) != !it.member {
		return nil
	}
	ok, err := x.hub.rooms.IsMember(ctx, it.room, x.s.Account)
	if err != nil {
		return fmt.Errorf("check membership: %w", err)
	}
	if ok != it.member {
		return nil
	}
	// A joined group is subscribed before its notice goes out, so nothing appended after the client's fetch is missed.
	if it.member {
		if err := x.s.addRooms(it.room); err != nil {
			return fmt.Errorf("subscribe to a room: %w", err)
		}
	}
	if err := x.send(groupLogMessage(it.room, 0)); err != nil {
		return fmt.Errorf("send group log item: %w", err)
	}
	if !it.member {
		x.s.dropRoom(it.room)
		return nil
	}
	members, err := x.hub.rooms.Members(ctx, it.room)
	if err != nil {
		return fmt.Errorf("list members: %w", err)
	}
	x.hub.pres.onChange(x.s.Account, true)
	return x.sendPeers(ctx, members)
}

var ErrNoStream = errors.New("the device has no live stream")

// SetPresence changes the flags of the device's live stream, wherever the stream is held, and tells the
// replica holding it that the device is there.
func (h *Hub) SetPresence(ctx context.Context, from Principal, st PresenceState) error {
	if err := h.pres.Change(ctx, from.Account, from.Device, st); err != nil {
		return fmt.Errorf("set presence: %w", err)
	}
	return h.publish(ctx, accountHeardSubject(from.Account), from.Device)
}

// RelayGroupLog puts the new head of a group log on the group's subject for the replicas holding its streams.
func (h *Hub) RelayGroupLog(ctx context.Context, group []byte, seq uint64) error {
	data, err := proto.Marshal(&deliveryv1.GroupLogItem{GroupId: group, Seq: seq})
	if err != nil {
		return fmt.Errorf("marshal group log notice: %w", err)
	}
	return h.publish(ctx, roomLogSubject(group), data)
}

// RelayWelcome tells the streams of an account that a commit in the group carries a Welcome for one of its devices.
func (h *Hub) RelayWelcome(ctx context.Context, account, group []byte, seq uint64) error {
	data, err := proto.Marshal(&deliveryv1.GroupLogItem{GroupId: group, Seq: seq})
	if err != nil {
		return fmt.Errorf("marshal welcome notice: %w", err)
	}
	return h.publish(ctx, accountWelcomeSubject(account), data)
}

func (h *Hub) publish(ctx context.Context, subject string, data []byte) error {
	if err := h.wire.Publish(ctx, subject, data); err != nil {
		return fmt.Errorf("relay on %s: %w", subject, err)
	}
	return nil
}

// RelayChain tells the account's own streams and the streams of every room it is in that its chain grew.
func (h *Hub) RelayChain(ctx context.Context, account []byte, seq uint64) error {
	data, err := proto.Marshal(&deliveryv1.ChainNotice{AccountId: account, Seq: seq})
	if err != nil {
		return fmt.Errorf("marshal chain notice: %w", err)
	}
	if err := h.publish(ctx, accountChainSubject(account), data); err != nil {
		return err
	}
	rooms, err := h.rooms.RoomIDs(ctx, account)
	if err != nil {
		return fmt.Errorf("list rooms: %w", err)
	}
	for _, r := range rooms {
		if err := h.publish(ctx, roomChainSubject(r), data); err != nil {
			return err
		}
	}
	return nil
}

// RelayMembership forwards a membership change, as the serialized event, to the account's streams.
func (h *Hub) RelayMembership(ctx context.Context, account, payload []byte) error {
	return h.publish(ctx, accountRoomsSubject(account), payload)
}

// RelayJoinRequest forwards a join request, as the serialized event, to the invite author's streams.
func (h *Hub) RelayJoinRequest(ctx context.Context, account, payload []byte) error {
	return h.publish(ctx, accountJoinSubject(account), payload)
}

// RelayAccessLost ends the streams of a revoked device, or of every device of an account when device is empty.
func (h *Hub) RelayAccessLost(ctx context.Context, account, device []byte) error {
	return h.publish(ctx, accountAccessSubject(account), device)
}
