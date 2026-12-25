package application

import (
	"bytes"
	"context"
	"errors"
	"log/slog"
	"sync/atomic"
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

var errSubscribe = errors.New("subscribe refused")

type testClock struct{ now time.Time }

func (c *testClock) Now() time.Time { return c.now }

// failingWire accepts every subscription except the one on failOn; the bus is the one adapter that cannot
// be made to fail at a chosen subject.
type failingWire struct {
	failOn string
}

func (w failingWire) Subscribe(subject string, _ func(context.Context, string, []byte)) (func(), error) {
	if subject == w.failOn {
		return nil, errSubscribe
	}
	return func() {}, nil
}

func (failingWire) Flush() error { return nil }

func (failingWire) Publish(context.Context, string, []byte) error { return nil }

func (failingWire) OnLost(func()) {}

// slowWire holds a flush until release is closed once slow is set, as a bus that answers late does.
type slowWire struct {
	failingWire
	slow     atomic.Bool
	flushing chan struct{}
	release  chan struct{}
}

func (w *slowWire) Flush() error {
	if w.slow.Load() {
		w.flushing <- struct{}{}
		<-w.release
	}
	return nil
}

func TestAStreamWaitingForTheBusHoldsBackNoOtherStream(t *testing.T) {
	t.Parallel()
	wire := &slowWire{flushing: make(chan struct{}, 8), release: make(chan struct{})}
	h := newTestHub(wire, &testClock{now: time.Now()})
	first, err := h.register([]byte("account-a"), []byte("device-a"))
	if err != nil {
		t.Fatal(err)
	}
	second, err := h.register([]byte("account-b"), []byte("device-b"))
	if err != nil {
		t.Fatal(err)
	}
	wire.slow.Store(true)
	done := make(chan error, 2)
	go func() { done <- first.addRooms([]byte("room-a"), []byte("room-b"), []byte("room-c")) }()
	go func() { done <- second.addRooms([]byte("room-d")) }()
	for waiting := range 2 {
		select {
		case <-wire.flushing:
		case <-time.After(5 * time.Second):
			t.Fatalf("%d streams wait for the bus, want both: one holds the other back", waiting)
		}
	}
	close(wire.release)
	for range 2 {
		if err := <-done; err != nil {
			t.Fatal(err)
		}
	}
	if extra := len(wire.flushing); extra != 0 {
		t.Fatalf("%d round trips more than one for each stream", extra)
	}
	h.unregister(first, true)
	h.unregister(second, true)
}

func newTestHub(wire Wire, clock *testClock) *Hub {
	log := slog.New(slog.DiscardHandler)
	registry := prometheus.NewRegistry()
	return NewHub(registry, wire, nil, nil, nil, NewPresence(registry, nil, nil, clock, log), clock, log, Tuning{})
}

func TestFailedAddRoomsLeavesNoTraceAndTakesNoReference(t *testing.T) {
	t.Parallel()
	room := bytes.Repeat([]byte{1}, 32)
	h := newTestHub(failingWire{failOn: roomSubjects(room)}, &testClock{now: time.Now()})
	other, err := h.register([]byte("account-a"), []byte("device-a"))
	if err != nil {
		t.Fatal(err)
	}
	if err := h.acquire("kv."+string(room), func() (func(), error) { return func() {}, nil }); err != nil {
		t.Fatal(err)
	}
	s, err := h.register([]byte("account-b"), []byte("device-b"))
	if err != nil {
		t.Fatal(err)
	}
	if err := s.addRooms(room); !errors.Is(err, errSubscribe) {
		t.Fatalf("addRooms: %v, want the subscribe error", err)
	}
	if s.hasRoom(room) || len(h.byRoom) != 0 {
		t.Fatal("a failed addRooms left the room on the stream")
	}
	h.unregister(s, true)
	if sub := h.subs["kv."+string(room)]; sub == nil || sub.refs != 1 {
		t.Fatalf("the reference of another holder was released: %+v", sub)
	}
	h.unregister(other, true)
}

func TestAStreamHoldsOneSubscriptionForItsAccountAndOnePerRoom(t *testing.T) {
	t.Parallel()
	h := newTestHub(failingWire{}, &testClock{now: time.Now()})
	s, err := h.register([]byte("account-a"), []byte("device-a"))
	if err != nil {
		t.Fatal(err)
	}
	for _, room := range []string{"room-a", "room-b"} {
		if err := s.addRooms([]byte(room)); err != nil {
			t.Fatal(err)
		}
	}
	if got := h.Subscriptions(); got != 3 {
		t.Fatalf("a stream with two rooms holds %d subscriptions, want 3", got)
	}
	h.unregister(s, true)
	if got := h.Subscriptions(); got != 0 {
		t.Fatalf("%d subscriptions left after the stream ended", got)
	}
}

// hungOnceRooms answers the first RoomIDs only when its context ends, as a query that hangs does.
type hungOnceRooms struct {
	Rooms
	calls atomic.Int32
}

func (r *hungOnceRooms) RoomIDs(ctx context.Context, _ []byte) ([][]byte, error) {
	if r.calls.Add(1) == 1 {
		<-ctx.Done()
		return nil, ctx.Err()
	}
	return nil, nil
}

type emptyLastSeen struct{ LastSeenStore }

func (emptyLastSeen) LastSeen(context.Context, [][]byte) (map[string]time.Time, error) {
	return nil, nil
}

func TestPresenceIsPushedAgainAfterAHungRead(t *testing.T) {
	t.Parallel()
	log := slog.New(slog.DiscardHandler)
	registry, clock, rooms := prometheus.NewRegistry(), &testClock{now: time.Now()}, &hungOnceRooms{}
	pres := NewPresence(registry, nil, emptyLastSeen{}, clock, log)
	h := NewHub(registry, failingWire{}, nil, rooms, nil, pres, clock, log, Tuning{PresencePush: 50 * time.Millisecond})
	account := []byte("account-a")
	waitCalls := func(n int32) {
		t.Helper()
		for deadline := time.Now().Add(5 * time.Second); rooms.calls.Load() < n; time.Sleep(time.Millisecond) {
			if time.Now().After(deadline) {
				t.Fatalf("RoomIDs ran %d times, want %d: the account's push never came back", rooms.calls.Load(), n)
			}
		}
	}
	h.schedulePresence(account, true)
	waitCalls(1)
	h.schedulePresence(account, true)
	waitCalls(2)
}

func (emptyLastSeen) TouchLastSeen(context.Context, []byte, time.Time) error { return nil }

func (emptyLastSeen) DevicesLastSeen(context.Context, []byte) (map[string]time.Time, error) {
	return nil, nil
}

func TestLastSeenTouchTimesDoNotPileUp(t *testing.T) {
	t.Parallel()
	clock := &testClock{now: time.Now()}
	p := NewPresence(prometheus.NewRegistry(), nil, emptyLastSeen{}, clock, slog.New(slog.DiscardHandler))
	if err := p.touch(t.Context(), []byte("account-a"), true); err != nil {
		t.Fatal(err)
	}
	p.expire(t.Context())
	if len(p.lastTouch) != 1 {
		t.Fatalf("%d touch times right after a touch, want the one that holds back the next write", len(p.lastTouch))
	}
	clock.now = clock.now.Add(lastSeenInterval)
	p.expire(t.Context())
	if len(p.lastTouch) != 0 {
		t.Fatalf("%d touch times kept after they stopped mattering", len(p.lastTouch))
	}
}

func TestStreamEndsAsSlowOnlyWhenItsQueueOverflows(t *testing.T) {
	t.Parallel()
	h := newTestHub(failingWire{}, &testClock{now: time.Now()})
	s, err := h.register([]byte("account-a"), []byte("device-a"))
	if err != nil {
		t.Fatal(err)
	}
	defer h.unregister(s, true)
	for i := range streamBuffer {
		s.push(item{kind: itemGroupLog, seq: uint64(i)})
	}
	if _, ok := s.queue.pop(); !ok {
		t.Fatal("the queue lost an item")
	}
	s.push(item{kind: itemGroupLog, seq: streamBuffer})
	select {
	case <-s.closed:
		t.Fatalf("a queue with room ended the stream: %v", s.err)
	default:
	}
	s.push(item{kind: itemGroupLog})
	select {
	case <-s.closed:
	default:
		t.Fatal("an overflowing queue kept the stream open")
	}
	if !errors.Is(s.err, ErrSlowConsumer) {
		t.Fatalf("stream ended with %v, want ErrSlowConsumer", s.err)
	}
	for want := uint64(1); want <= streamBuffer; want++ {
		it, ok := s.queue.pop()
		if !ok || it.seq != want {
			t.Fatalf("pop %d = %d %v, want items in order", want, it.seq, ok)
		}
	}
}
