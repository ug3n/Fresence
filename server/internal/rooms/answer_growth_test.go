package rooms_test

import (
	"context"
	"testing"

	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
)

// onCharge runs meanwhile between the size of an answer and its load, and keeps what was charged.
type onCharge struct {
	meanwhile func()
	charged   int
}

func (c *onCharge) wrap(charge application.HoldAnswer) application.HoldAnswer {
	return func(ctx context.Context, bytes int) error {
		if run := c.meanwhile; run != nil {
			c.meanwhile, c.charged = nil, bytes
			run()
		}
		return charge(ctx, bytes)
	}
}

func TestALogPageThatGrowsAfterItsSizeStaysWithinTheCharge(t *testing.T) {
	t.Parallel()
	hook := &onCharge{}
	w := newWorld(t, fx.Decorate(hook.wrap))
	alice := w.register("alice")
	group := w.newGroup(alice, "growing")
	send := func(n int) {
		for range n {
			if err := w.sendLarge(alice, group, 0); err != nil {
				t.Fatal(err)
			}
		}
	}
	send(2)

	hook.meanwhile = func() { send(5) }
	res, err := w.log(alice, group, 0)
	if err != nil {
		t.Fatal(err)
	}

	loaded := 0
	for _, e := range res.GetEntries() {
		loaded += len(e.GetMessage())
	}
	if len(res.GetEntries()) != 2 || loaded != hook.charged {
		t.Fatalf("a page charged %d bytes for 2 entries carries %d bytes in %d entries", hook.charged, loaded, len(res.GetEntries()))
	}
}

func TestWelcomesThatArriveAfterTheirSizeWaitForTheNextCall(t *testing.T) {
	t.Parallel()
	hook := &onCharge{}
	w := newWorld(t, fx.Decorate(hook.wrap))
	mallory := w.register("mallory")
	send := func(label string, n int) {
		sender := w.register(label)
		if err := w.commitLarge(sender, w.newGroup(sender, label), 0, repeat(mallory, n)); err != nil {
			t.Fatal(err)
		}
	}
	send("first", 1)

	hook.meanwhile = func() { send("second", 3) }
	res, err := w.rooms.GetWelcomes(w.as(mallory), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		t.Fatal(err)
	}

	if len(res.GetWelcomes()) != 1 || hook.charged != largeMessageBytes {
		t.Fatalf("an answer charged %d bytes for one Welcome carries %d", hook.charged, len(res.GetWelcomes()))
	}
}
