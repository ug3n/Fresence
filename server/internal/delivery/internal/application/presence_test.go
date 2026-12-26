package application_test

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/nats-io/nats.go/jetstream"
	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/otel/trace/noop"
	"google.golang.org/protobuf/proto"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

var account, device = []byte("account-a"), []byte("device-a")

// heldPresence runs a hook before a write of the real bucket, to interleave two calls at a chosen point.
type heldPresence struct {
	application.PresenceStore
	beforePut    func()
	beforeDelete func()
}

func (s *heldPresence) Put(ctx context.Context, account, device []byte, st application.PresenceState) (uint64, error) {
	if s.beforePut != nil {
		s.beforePut()
	}
	return s.PresenceStore.Put(ctx, account, device, st)
}

func (s *heldPresence) Delete(ctx context.Context, account, device []byte, revision uint64) error {
	if hook := s.beforeDelete; hook != nil {
		s.beforeDelete = nil
		hook()
	}
	return s.PresenceStore.Delete(ctx, account, device, revision)
}

type wallClock struct{}

func (wallClock) Now() time.Time { return time.Now() }

type noLastSeen struct{}

func (noLastSeen) TouchLastSeen(context.Context, []byte, time.Time) error { return nil }

func (noLastSeen) LastSeen(context.Context, [][]byte) (map[string]time.Time, error) { return nil, nil }

func (noLastSeen) DeleteLastSeen(context.Context, []byte) error { return nil }

func (noLastSeen) TouchDeviceLastSeen(context.Context, []byte, []byte, time.Time) error { return nil }

func (noLastSeen) DevicesLastSeen(context.Context, []byte) (map[string]time.Time, error) {
	return nil, nil
}

func (noLastSeen) DeleteDeviceLastSeen(context.Context, []byte, []byte) error { return nil }

type noRooms struct{ application.Rooms }

func (noRooms) RoomIDs(context.Context, []byte) ([][]byte, error) { return nil, nil }

func (noRooms) Peers(context.Context, []byte) ([][]byte, error) { return nil, nil }

type liveDevices struct{}

func (liveDevices) DeviceActive(context.Context, []byte, []byte) (uint64, bool, error) {
	return 0, true, nil
}

type noChains struct{}

func (noChains) ChainHeads(context.Context, [][]byte) (map[string]uint64, error) { return nil, nil }

type replica struct {
	bus   *platform.Bus
	store *heldPresence
	pres  *application.Presence
	hub   *application.Hub
}

func newReplica(t *testing.T) *replica {
	t.Helper()
	return newReplicaOn(t, platformtest.NATS(t).URL())
}

func newReplicaOn(t *testing.T, natsURL string) *replica {
	t.Helper()
	log := slog.New(slog.DiscardHandler)
	bus := platform.NewBus(platform.Config{NATSURL: natsURL}, log, noop.NewTracerProvider())
	if err := bus.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = bus.Stop(context.Background()) })
	store := &heldPresence{PresenceStore: infrastructure.NewPresenceStore(bus)}
	registry := prometheus.NewRegistry()
	clock := wallClock{}
	pres := application.NewPresence(registry, store, noLastSeen{}, clock, log)
	hub := application.NewHub(registry, infrastructure.NewWire(bus), liveDevices{}, noRooms{}, noChains{}, pres, clock, log, application.Tuning{})
	return &replica{bus: bus, store: store, pres: pres, hub: hub}
}

func (r *replica) keys(t *testing.T) int {
	t.Helper()
	kv, err := r.bus.KeyValue(t.Context(), platform.BucketPresence)
	if err != nil {
		t.Fatal(err)
	}
	keys, err := kv.Keys(t.Context())
	if errors.Is(err, jetstream.ErrNoKeysFound) {
		return 0
	}
	if err != nil {
		t.Fatal(err)
	}
	return len(keys)
}

func (r *replica) view(t *testing.T) application.PresenceView {
	t.Helper()
	views, err := r.pres.Snapshot(t.Context(), [][]byte{account})
	if err != nil {
		t.Fatal(err)
	}
	return views[string(account)]
}

func TestAnAccountThatLeftBeforeARestartIsNotKeptOnlineByAnOlderVersion(t *testing.T) {
	t.Parallel()
	nats := platformtest.NATS(t)
	before := newReplicaOn(t, nats.URL())
	if err := before.pres.Attach(t.Context(), account, device, application.PresenceState{Present: true}); err != nil {
		t.Fatal(err)
	}
	held := before.view(t)
	if err := before.pres.Remove(t.Context(), account, device, true); err != nil {
		t.Fatal(err)
	}
	kv, err := before.bus.KeyValue(t.Context(), platform.BucketPresence)
	if err != nil {
		t.Fatal(err)
	}
	if err := kv.PurgeDeletes(t.Context(), jetstream.DeleteMarkersOlderThan(-1)); err != nil {
		t.Fatal(err)
	}

	after := newReplicaOn(t, nats.URL())
	if err := after.hub.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	told := after.view(t)

	if told.Online || told.Version < held.Version {
		t.Fatalf("after the restart online=%t at version %d, a client holding online at version %d ignores a lower one",
			told.Online, told.Version, held.Version)
	}
}

type joinedRoom struct{ noRooms }

func (joinedRoom) IsMember(context.Context, []byte, []byte) (bool, error) { return true, nil }

func (joinedRoom) Members(context.Context, []byte) ([][]byte, error) { return nil, nil }

func TestEntryAppendedAsSoonAsAStreamHearsOfItsNewGroupIsNotLost(t *testing.T) {
	t.Parallel()
	r := newReplica(t)
	registry, log := prometheus.NewRegistry(), slog.New(slog.DiscardHandler)
	pres := application.NewPresence(registry, r.store, noLastSeen{}, wallClock{}, log)
	hub := application.NewHub(registry, infrastructure.NewWire(r.bus), liveDevices{}, joinedRoom{}, noChains{}, pres, wallClock{}, log, application.Tuning{})
	room := []byte("room-a")
	joined, err := proto.Marshal(&roomsv1.MembershipChanged{AccountId: account, GroupId: room, Member: true})
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	var appended bool
	err = hub.Run(ctx, application.Principal{Account: account, Device: device}, &deliveryv1.SubscribeRequest{}, func(m *deliveryv1.SubscribeResponse) error {
		switch item := m.GetGroupLog(); {
		case m.GetHeartbeat() != nil:
			return hub.RelayMembership(ctx, account, joined)
		case item != nil && item.GetSeq() == 0:
			return hub.RelayGroupLog(ctx, room, 1)
		case item.GetSeq() == 1:
			appended = true
			cancel()
		}
		return nil
	})
	if !appended {
		t.Fatalf("the entry appended after the group's notice never reached the stream: %v", err)
	}
}

func TestSetPresenceWhileTheLastStreamEndsLeavesNoDeviceOnline(t *testing.T) {
	t.Parallel()
	r := newReplica(t)
	from := application.Principal{Account: account, Device: device}
	if err := r.pres.Attach(t.Context(), account, device, application.PresenceState{Present: true}); err != nil {
		t.Fatal(err)
	}
	r.store.beforeDelete = func() {
		if err := r.hub.SetPresence(t.Context(), from, application.PresenceState{Present: true}); err != nil {
			t.Error(err)
		}
	}

	if err := r.pres.Remove(t.Context(), account, device, true); err != nil {
		t.Fatal(err)
	}
	if n := r.keys(t); n != 0 {
		t.Fatalf("%d presence keys of a device with no stream", n)
	}
}

func TestSetPresenceAfterTheLastStreamEndedDoesNotBringTheDeviceBack(t *testing.T) {
	t.Parallel()
	r := newReplica(t)
	from := application.Principal{Account: account, Device: device}
	if err := r.pres.Attach(t.Context(), account, device, application.PresenceState{Present: true}); err != nil {
		t.Fatal(err)
	}
	if err := r.pres.Remove(t.Context(), account, device, true); err != nil {
		t.Fatal(err)
	}

	err := r.hub.SetPresence(t.Context(), from, application.PresenceState{Present: true})
	if !errors.Is(err, application.ErrNoStream) {
		t.Fatalf("set presence after the stream ended: %v, want no stream", err)
	}
	if n := r.keys(t); n != 0 {
		t.Fatalf("%d presence keys of a device with no stream", n)
	}
}

func TestAReplacedStreamEndsOnlyAfterItsReplacementPublishedPresence(t *testing.T) {
	t.Parallel()
	r := newReplica(t)
	from := application.Principal{Account: account, Device: device}
	var puts atomic.Int32
	held, release := make(chan struct{}), make(chan struct{})
	releasePut := sync.OnceFunc(func() { close(release) })
	r.store.beforePut = func() {
		if puts.Add(1) == 4 {
			close(held)
			<-release
		}
	}
	ctx, cancel := context.WithCancel(t.Context())
	var streams sync.WaitGroup
	defer streams.Wait()
	defer cancel()
	defer releasePut()
	ended := make(chan error, 4)
	open := func() {
		opened := make(chan struct{})
		var once sync.Once
		streams.Go(func() {
			ended <- r.hub.Run(ctx, from, &deliveryv1.SubscribeRequest{Present: true}, func(m *deliveryv1.SubscribeResponse) error {
				if m.GetHeartbeat() != nil {
					once.Do(func() { close(opened) })
				}
				return nil
			})
		})
		select {
		case <-opened:
		case <-held:
		}
	}
	for range 4 {
		open()
	}

	select {
	case err := <-ended:
		t.Fatalf("a stream ended (%v) before its replacement published presence, so a presence set now is overwritten", err)
	case <-time.After(300 * time.Millisecond):
	}
	releasePut()
	select {
	case err := <-ended:
		if !errors.Is(err, application.ErrStreamReplaced) {
			t.Fatalf("the replaced stream ended with %v", err)
		}
	case <-time.After(15 * time.Second):
		t.Fatal("the oldest stream was never replaced")
	}
}
