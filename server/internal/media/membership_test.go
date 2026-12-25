package media_test

import (
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestForeignRemovalDoesNotDeleteTheVictimsMedia(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol, dave := w.register("alice"), w.register("bob"), w.register("carol"), w.register("dave")
	a, b := w.newRoom(alice), w.newRoom(alice)
	w.join(a, alice, bob)
	w.join(a, alice, carol)
	w.join(b, alice, bob)
	w.join(b, alice, dave)
	id := w.upload(bob, photoTo(24*time.Hour, a, b), payload(1000, 6))
	for name, p := range map[string]*person{"carol of A": carol, "dave of B": dave} {
		if _, err := w.getMedia(w.first, p, id); err != nil {
			t.Fatalf("%s before the removal: %v", name, err)
		}
	}

	w.kick(a, alice, bob)
	w.kick(b, alice, bob)

	platformtest.Eventually(t, "the readers stop seeing the object of an owner another account removed", func() bool {
		_, errA := w.getMedia(w.first, carol, id)
		_, errB := w.getMedia(w.first, dave, id)
		return connect.CodeOf(errA) == connect.CodeNotFound && connect.CodeOf(errB) == connect.CodeNotFound
	})
	if keys := w.objectKeys(); len(keys) != 1 {
		t.Fatalf("a removal another account claims deleted the object: %v", keys)
	}
}

func TestOwnerLeavingEveryRoomDeletesTheObject(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a, b := w.newRoom(bob), w.newRoom(carol)
	w.join(a, bob, alice)
	w.join(b, carol, alice)
	id := w.upload(alice, photoTo(24*time.Hour, a, b), payload(1000, 9))

	w.leave(a, alice)
	if keys := w.objectKeys(); len(keys) != 1 {
		t.Fatalf("the object must stay while room B holds it: %v", keys)
	}
	w.leave(b, alice)

	platformtest.Eventually(t, "the object is deleted once its owner left every room", func() bool { return len(w.objectKeys()) == 0 })
	_, err := w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
}

func TestALateLeftEventKeepsTheRoomOnMediaPostedAfterRejoining(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(bob)
	w.join(a, bob, alice)
	old := w.upload(alice, photoTo(24*time.Hour, a), payload(1000, 41))

	w.first.app.Bus.Hang()
	w.leave(a, alice)
	w.join(a, bob, alice)
	posted := w.upload(alice, photoTo(24*time.Hour, a), payload(1000, 42))
	w.first.app.Bus.Up()

	platformtest.Eventually(t, "the object posted before leaving is removed", func() bool {
		_, err := w.getMedia(w.first, alice, old)
		return connect.CodeOf(err) == connect.CodeNotFound
	})
	if _, err := w.getMedia(w.first, bob, posted); err != nil {
		t.Fatalf("the object posted after rejoining: %v", err)
	}
}

func TestKickedReaderLosesTheObjectAtOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	w.join(a, alice, carol)
	id := w.upload(alice, photoTo(24*time.Hour, a), payload(1000, 8))
	if _, err := w.getMedia(w.first, bob, id); err != nil {
		t.Fatalf("bob before the kick: %v", err)
	}

	w.kick(a, alice, bob)

	_, err := w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	if _, err := w.getMedia(w.first, carol, id); err != nil {
		t.Fatalf("carol, still in the room: %v", err)
	}
	if _, err := w.getMedia(w.first, alice, id); err != nil {
		t.Fatalf("the owner: %v", err)
	}
}

func TestOwnerLeavingOneRoomKeepsTheObjectForTheOthers(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a, b := w.newRoom(bob), w.newRoom(carol)
	w.join(a, bob, alice)
	w.join(b, carol, alice)
	id := w.upload(alice, photoTo(24*time.Hour, a, b), payload(1000, 7))
	if _, err := w.getMedia(w.first, bob, id); err != nil {
		t.Fatal(err)
	}

	w.leave(a, alice)

	platformtest.Eventually(t, "bob, who only shares room A with the owner, loses the object", func() bool {
		_, err := w.getMedia(w.first, bob, id)
		return connect.CodeOf(err) == connect.CodeNotFound
	})
	if _, err := w.getMedia(w.first, carol, id); err != nil {
		t.Fatalf("carol of room B, where the owner stays: %v", err)
	}
	if keys := w.objectKeys(); len(keys) != 1 {
		t.Fatalf("the object must stay while room B holds it: %v", keys)
	}
}
