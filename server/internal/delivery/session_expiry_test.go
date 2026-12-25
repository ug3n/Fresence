package delivery_test

import (
	"testing"
	"time"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
)

func TestAnOpenStreamEndsWithItsSession(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "expired")
	w.add(group, alice, bob)
	feed := w.subscribe(bob)
	feed.waitOpen()

	w.clock.Advance(7 * 24 * time.Hour)
	alice.token = w.signInActor(alice.actor)
	if _, err := w.delivery.SetPresence(w.as(bob), &deliveryv1.SetPresenceRequest{}); err == nil {
		t.Fatal("the session of bob is still accepted, so this test shows nothing")
	}
	seq := w.send(group, alice)

	select {
	case <-feed.done:
	case <-time.After(5 * time.Second):
		t.Errorf("the stream is open 6 days after its session expired; items of the group: %v, the new entry is %d", feed.logItems(group), seq)
	}
}
