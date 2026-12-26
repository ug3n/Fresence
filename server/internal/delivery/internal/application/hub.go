package application

import (
	"bytes"
	"cmp"
	"context"
	"encoding/hex"
	"fmt"
	"log/slog"
	"slices"
	"sync"
	"time"

	"go.opentelemetry.io/otel/trace"
	"google.golang.org/protobuf/proto"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	streamBuffer = 512
	// maxDeviceStreams is how many streams a device may hold on one replica; opening one more ends the oldest.
	maxDeviceStreams = 3
	// The client's reconnect loop opens about 8 streams in its first minute and one a minute after that.
	streamOpenBurst = 6
	streamOpenEvery = 10 * time.Second
)

func roomLogSubject(room []byte) string   { return "room." + hex.EncodeToString(room) + ".log" }
func roomChainSubject(room []byte) string { return "room." + hex.EncodeToString(room) + ".chain" }
func accountRoomsSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".rooms" }
func accountChainSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".chain" }

func accountJoinSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".joins" }

func accountWelcomeSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".welcomes" }

func accountAccessSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".access" }

func accountHeardSubject(a []byte) string { return "account." + hex.EncodeToString(a) + ".heard" }

func roomSubjects(room []byte) string { return "room." + hex.EncodeToString(room) + ".*" }
func accountSubjects(a []byte) string { return "account." + hex.EncodeToString(a) + ".*" }

type subscription struct {
	refs   int
	cancel func()
}

// Hub fans notices of the bus out to the streams of this replica. It holds a bus subscription for a
// room, an account or a device only while a local stream is interested.
type Hub struct {
	wire    Wire
	devices Devices
	rooms   Rooms
	chains  ChainHeads
	pres    *Presence
	clock   platform.Clock
	log     *slog.Logger
	tuning  Tuning
	metrics streamMetrics
	opens   *platform.KeyedLimiter

	subMu sync.Mutex
	subs  map[string]*subscription

	mu        sync.Mutex
	streams   map[*Stream]struct{}
	byRoom    map[string]map[*Stream]struct{}
	byAccount map[string]map[*Stream]struct{}
	byDevice  map[string]map[*Stream]struct{}
	lastID    uint64
	stopped   bool

	pushMu    sync.Mutex
	pushing   map[string]bool
	pushAgain map[string]bool
}

func (h *Hub) indexIn(m map[string]map[*Stream]struct{}, key string, s *Stream) {
	if m[key] == nil {
		m[key] = map[*Stream]struct{}{}
	}
	m[key][s] = struct{}{}
}

func (h *Hub) indexOut(m map[string]map[*Stream]struct{}, key string, s *Stream) {
	delete(m[key], s)
	if len(m[key]) == 0 {
		delete(m, key)
	}
}

// targets returns a copy of the streams under key, so a handler pushes without the hub lock.
func (h *Hub) targets(m map[string]map[*Stream]struct{}, key []byte) []*Stream {
	h.mu.Lock()
	defer h.mu.Unlock()
	out := make([]*Stream, 0, len(m[string(key)]))
	for s := range m[string(key)] {
		out = append(out, s)
	}
	return out
}

func (h *Hub) acquire(key string, open func() (func(), error)) error {
	h.subMu.Lock()
	defer h.subMu.Unlock()
	if sub := h.subs[key]; sub != nil {
		sub.refs++
		return nil
	}
	cancel, err := open()
	if err != nil {
		return err
	}
	h.subs[key] = &subscription{refs: 1, cancel: cancel}
	return nil
}

func (h *Hub) release(key string) {
	h.subMu.Lock()
	defer h.subMu.Unlock()
	sub := h.subs[key]
	if sub == nil {
		return
	}
	if sub.refs--; sub.refs == 0 {
		sub.cancel()
		delete(h.subs, key)
	}
}

// Subscriptions is the number of bus subscriptions held, for tests of interest-based subscribing.
func (h *Hub) Subscriptions() int {
	h.subMu.Lock()
	defer h.subMu.Unlock()
	return len(h.subs)
}

// noticeHandlers is keyed by the full subject.
type noticeHandlers map[string]func(ctx context.Context, data []byte)

// listen holds one subscription for all the handlers, since nats.go runs a goroutine for each subscription.
func (h *Hub) listen(subjects string, handlers noticeHandlers) error {
	return h.acquire(subjects, func() (func(), error) {
		return h.wire.Subscribe(subjects, func(ctx context.Context, subject string, data []byte) {
			if handle := handlers[subject]; handle != nil {
				handle(ctx, data)
			}
		})
	})
}

func (h *Hub) acquireRoom(room []byte) error {
	return h.listen(roomSubjects(room), noticeHandlers{
		roomLogSubject(room):   h.onGroupLog(room),
		roomChainSubject(room): h.onChain(h.byRoom, room),
	})
}

func (h *Hub) releaseRoom(room []byte) { h.release(roomSubjects(room)) }

func (h *Hub) acquireAccount(account []byte) error {
	return h.listen(accountSubjects(account), noticeHandlers{
		accountRoomsSubject(account):   h.onMembership(account),
		accountChainSubject(account):   h.onChain(h.byAccount, account),
		accountAccessSubject(account):  h.onAccessLost(account),
		accountJoinSubject(account):    h.onJoinRequest(account),
		accountWelcomeSubject(account): h.onWelcome(account),
		accountHeardSubject(account):   h.onHeard(account),
	})
}

func (h *Hub) releaseAccount(account []byte) { h.release(accountSubjects(account)) }

func (h *Hub) onGroupLog(group []byte) func(context.Context, []byte) {
	return func(ctx context.Context, data []byte) {
		var n deliveryv1.GroupLogItem
		if proto.Unmarshal(data, &n) != nil {
			h.log.ErrorContext(ctx, "delivery_group_log_notice_malformed", "group", hex.EncodeToString(group))
			return
		}
		msg := &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_GroupLog{GroupLog: &n}}
		for _, s := range h.targets(h.byRoom, group) {
			s.push(item{kind: itemGroupLog, room: group, seq: n.GetSeq(), msg: msg, trace: trace.SpanContextFromContext(ctx), committed: committedOf(ctx)})
		}
	}
}

func (h *Hub) onChain(index map[string]map[*Stream]struct{}, key []byte) func(context.Context, []byte) {
	return func(ctx context.Context, data []byte) {
		var n deliveryv1.ChainNotice
		if proto.Unmarshal(data, &n) != nil {
			return
		}
		msg := &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_ChainNotice{ChainNotice: &n}}
		for _, s := range h.targets(index, key) {
			s.push(item{kind: itemChain, account: n.GetAccountId(), seq: n.GetSeq(), msg: msg, trace: trace.SpanContextFromContext(ctx), committed: committedOf(ctx)})
		}
	}
}

func (h *Hub) onMembership(account []byte) func(context.Context, []byte) {
	return func(ctx context.Context, data []byte) {
		var m roomsv1.MembershipChanged
		if proto.Unmarshal(data, &m) != nil {
			return
		}
		for _, s := range h.targets(h.byAccount, account) {
			s.push(item{kind: itemMembership, room: m.GetGroupId(), member: m.GetMember(), trace: trace.SpanContextFromContext(ctx), committed: committedOf(ctx)})
		}
	}
}

// onJoinRequest tells the one device a join request is for; the payload is the serialized JoinRequested event.
func (h *Hub) onJoinRequest(account []byte) func(context.Context, []byte) {
	return func(ctx context.Context, data []byte) {
		var j roomsv1.JoinRequested
		if proto.Unmarshal(data, &j) != nil {
			return
		}
		msg := &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_JoinRequest{JoinRequest: &deliveryv1.JoinRequestItem{GroupId: j.GetGroupId()}}}
		for _, s := range h.targets(h.byAccount, account) {
			if bytes.Equal(s.Device, j.GetDeviceId()) {
				s.push(item{kind: itemJoinRequest, room: j.GetGroupId(), msg: msg, trace: trace.SpanContextFromContext(ctx), committed: committedOf(ctx)})
			}
		}
	}
}

// onWelcome tells the streams of an account that a commit carries a Welcome for it; the group is not routed to them yet.
func (h *Hub) onWelcome(account []byte) func(context.Context, []byte) {
	return func(ctx context.Context, data []byte) {
		var n deliveryv1.GroupLogItem
		if proto.Unmarshal(data, &n) != nil {
			return
		}
		msg := &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_GroupLog{GroupLog: &n}}
		for _, s := range h.targets(h.byAccount, account) {
			s.push(item{kind: itemWelcome, room: n.GetGroupId(), seq: n.GetSeq(), msg: msg, trace: trace.SpanContextFromContext(ctx), committed: committedOf(ctx)})
		}
	}
}

// onHeard takes a call of the device in its payload as a sign of life of its streams.
func (h *Hub) onHeard(account []byte) func(context.Context, []byte) {
	return func(_ context.Context, device []byte) {
		for _, s := range h.targets(h.byAccount, account) {
			if bytes.Equal(s.Device, device) {
				s.hear()
			}
		}
	}
}

// onAccessLost ends the streams a notice names: the device in its payload, or every stream of the
// account when the payload is empty.
func (h *Hub) onAccessLost(account []byte) func(context.Context, []byte) {
	return func(_ context.Context, device []byte) {
		for _, s := range h.targets(h.byAccount, account) {
			if len(device) == 0 || bytes.Equal(s.Device, device) {
				s.end(ErrAccessRevoked, len(device) == 0)
			}
		}
	}
}

func (h *Hub) openStreams() float64 {
	h.mu.Lock()
	defer h.mu.Unlock()
	return float64(len(h.streams))
}

// Stop ends every stream and takes no new one: the listener still accepts calls when it runs.
func (h *Hub) Stop() {
	h.mu.Lock()
	h.stopped = true
	h.mu.Unlock()
	h.CloseAll(ErrServerStopping)
}

// CloseAll ends every stream of this replica with err.
func (h *Hub) CloseAll(err error) {
	h.mu.Lock()
	all := make([]*Stream, 0, len(h.streams))
	for s := range h.streams {
		all = append(all, s)
	}
	h.mu.Unlock()
	for _, s := range all {
		s.fail(err)
	}
}

func (h *Hub) register(account, device []byte) (*Stream, error) {
	s := &Stream{
		hub: h, Account: account, Device: device, rooms: map[string]bool{},
		queue: newQueue(), closed: make(chan struct{}), heard: make(chan struct{}, 1),
	}
	h.mu.Lock()
	if h.stopped {
		h.mu.Unlock()
		return nil, ErrServerStopping
	}
	h.lastID++
	s.id = h.lastID
	h.streams[s] = struct{}{}
	h.indexIn(h.byAccount, string(account), s)
	h.indexIn(h.byDevice, string(device), s)
	h.mu.Unlock()
	if err := h.acquireAccount(s.Account); err != nil {
		h.unregister(s, false)
		return nil, fmt.Errorf("subscribe to the account notices: %w", err)
	}
	if err := h.wire.Flush(); err != nil {
		h.unregister(s, true)
		return nil, fmt.Errorf("start the account notices: %w", err)
	}
	return s, nil
}

// replaceOlder ends the streams of the device that are over the limit once s is in. It runs after s has
// published its presence, so whoever sees one of them end can set presence without s overwriting it.
func (h *Hub) replaceOlder(s *Stream) {
	older := slices.DeleteFunc(h.targets(h.byDevice, s.Device), func(o *Stream) bool { return o.id > s.id })
	slices.SortFunc(older, func(a, b *Stream) int { return cmp.Compare(b.id, a.id) })
	for _, o := range older[min(maxDeviceStreams, len(older)):] {
		o.fail(ErrStreamReplaced)
	}
}

func (h *Hub) unregister(s *Stream, accountHeld bool) {
	s.mu.Lock()
	rooms := make([][]byte, 0, len(s.rooms))
	for r := range s.rooms {
		rooms = append(rooms, []byte(r))
	}
	s.mu.Unlock()
	for _, r := range rooms {
		s.dropRoom(r)
	}
	h.mu.Lock()
	delete(h.streams, s)
	h.indexOut(h.byAccount, string(s.Account), s)
	h.indexOut(h.byDevice, string(s.Device), s)
	h.mu.Unlock()
	if accountHeld {
		h.releaseAccount(s.Account)
	}
}

// schedulePresence pushes the presence of account from one worker per account: a change that arrives
// while a push is running makes the worker push again with the newest state, so the last push is
// always the newest. pushAgain holds whether any of the changes it stands for flipped the online flag.
func (h *Hub) schedulePresence(account []byte, onlineFlipped bool) {
	key := string(account)
	h.pushMu.Lock()
	if h.pushing[key] {
		h.pushAgain[key] = h.pushAgain[key] || onlineFlipped
		h.pushMu.Unlock()
		return
	}
	h.pushing[key] = true
	h.pushMu.Unlock()
	go func() {
		for flipped := onlineFlipped; ; {
			h.pushPresence(account, flipped)
			h.pushMu.Lock()
			next, again := h.pushAgain[key]
			if !again {
				delete(h.pushing, key)
				h.pushMu.Unlock()
				return
			}
			delete(h.pushAgain, key)
			h.pushMu.Unlock()
			flipped = next
		}
	}()
}

func (h *Hub) pushOwnPresence(ctx context.Context, account []byte, view PresenceView) {
	streams := h.targets(h.byAccount, account)
	if len(streams) == 0 {
		return
	}
	devices, err := h.pres.Devices(ctx, account)
	if err != nil {
		h.log.WarnContext(ctx, "delivery_presence_read_failed", "account", hex.EncodeToString(account), "error", err.Error())
		return
	}
	msg := ownPresenceMessage(account, view, devices)
	for _, s := range streams {
		s.push(item{kind: itemPresence, account: account, seq: view.Version, msg: msg})
	}
}

// pushPresence tells the account's own streams about its devices and, when its online state
// flipped, the streams that share a room with it.
func (h *Hub) pushPresence(account []byte, onlineFlipped bool) {
	ctx, cancel := context.WithTimeout(context.Background(), h.tuning.PresencePush)
	defer cancel()
	views, err := h.pres.Snapshot(ctx, [][]byte{account})
	if err != nil {
		h.log.WarnContext(ctx, "delivery_presence_read_failed", "account", hex.EncodeToString(account), "error", err.Error())
		return
	}
	view := views[string(account)]
	h.pushOwnPresence(ctx, account, view)
	if !onlineFlipped {
		return
	}
	rooms, err := h.rooms.RoomIDs(ctx, account)
	if err != nil {
		h.log.WarnContext(ctx, "delivery_presence_rooms_failed", "account", hex.EncodeToString(account), "error", err.Error())
		return
	}
	msg := presenceMessage(account, view)
	pushed := map[*Stream]bool{}
	for _, room := range rooms {
		for _, s := range h.targets(h.byRoom, room) {
			// An own stream must not get the message without the devices.
			if !pushed[s] && !bytes.Equal(s.Account, account) {
				pushed[s] = true
				s.push(item{kind: itemPresence, account: account, seq: view.Version, msg: msg})
			}
		}
	}
}
