package delivery_test

import (
	"context"
	"fmt"
	"sync/atomic"
	"testing"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type countedRooms struct {
	delivery.Rooms
	queries atomic.Int32
}

func (r *countedRooms) RoomIDs(ctx context.Context, account []byte) ([][]byte, error) {
	r.queries.Add(1)
	return r.Rooms.RoomIDs(ctx, account)
}

func (r *countedRooms) Members(ctx context.Context, room []byte) ([][]byte, error) {
	r.queries.Add(1)
	return r.Rooms.Members(ctx, room)
}

func (r *countedRooms) Peers(ctx context.Context, account []byte) ([][]byte, error) {
	r.queries.Add(1)
	return r.Rooms.Peers(ctx, account)
}

func TestOpeningAStreamWithThousandsOfRoomsTakesNoQueryForEach(t *testing.T) {
	t.Parallel()
	const count = 500
	counted := &countedRooms{}
	w := startWorld(t, true, fx.Decorate(func(r delivery.Rooms) delivery.Rooms {
		counted.Rooms = r
		return counted
	}))
	alice := w.register("alice")
	var owner *person
	var last []byte
	for i := range count {
		if i%platform.DefaultTierLimits.Linked.MaxRooms == 0 {
			owner = w.register(fmt.Sprintf("owner %d", i))
		}
		last = w.newGroup(owner, fmt.Sprintf("room %d", i))
		w.add(last, owner, alice)
	}
	stranger := w.register("stranger")
	w.invite(w.newGroup(stranger, "not confirmed"), stranger, alice)
	alice.token = w.signInActor(alice.actor)
	platformtest.Eventually(t, "the events of the rooms to be handled", func() bool {
		return w.total("fresence_outbox_pending") == 0 && w.total("fresence_bus_backlog") == 0
	})
	counted.queries.Store(0)
	before := w.deps.NATS.NumSubscriptions()

	f := w.subscribe(alice)
	f.waitOpen()

	if got := w.deps.NATS.NumSubscriptions() - before; got != count+1 {
		t.Errorf("the bus holds %d subscriptions more for the stream, want one for each confirmed room and one for the account", got)
	}
	if got := counted.queries.Load(); got > 4 {
		t.Errorf("opening the stream asked the rooms %d times", got)
	}
	f.waitForLog("the last room on the stream", last, 0)
	seq := w.send(last, owner)
	f.waitForLog("a message of the last room", last, seq)
}

func (w *world) total(name string) float64 {
	w.t.Helper()
	families, err := w.registry.Gather()
	if err != nil {
		w.t.Fatal(err)
	}
	var sum float64
	for _, f := range families {
		if f.GetName() != name {
			continue
		}
		for _, m := range f.GetMetric() {
			sum += m.GetGauge().GetValue()
		}
	}
	return sum
}
