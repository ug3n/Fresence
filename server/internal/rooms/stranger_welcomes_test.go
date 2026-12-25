package rooms_test

import (
	"fmt"
	"strconv"
	"testing"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

// befriend puts the others into a confirmed room of p.
func (w *world) befriend(p *person, others ...*person) {
	w.t.Helper()
	w.mustCommit(p, w.newGroup(p, "friends of "+string(p.actor.Device())), 0, others, nil)
}

func (w *world) fillWithStrangers(to *person, strangers, roomsEach int) {
	w.t.Helper()
	for s := range strangers {
		mallory := w.register(fmt.Sprintf("stranger %d of %x", s, to.actor.Device()))
		for r := range roomsEach {
			if err := w.inviteWith(mallory, fmt.Sprintf("trap %d-%d of %x", s, r, to.actor.Device()), to, []byte("welcome")); err != nil {
				w.t.Fatal(err)
			}
		}
	}
}

func TestStrangersCannotKeepADeviceOutOfTheRoomsOfItsFriends(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob, carol, eve := w.register("anna"), w.register("bob"), w.register("carol"), w.register("eve")
	w.befriend(bob, anna)
	asked := w.newGroup(carol, "asked")
	w.invite(carol, asked)
	w.ask(anna, asked, 1)
	w.fillWithStrangers(anna, 2, 8)

	platformtest.Expect(t, w.inviteWith(eve, "one more", anna, []byte("welcome")), connect.CodeResourceExhausted, "welcome_quota")
	for i := range 8 {
		if err := w.inviteWith(bob, "friends"+strconv.Itoa(i), anna, []byte("welcome")); err != nil {
			t.Fatalf("a friend cannot add anna to room %d: %v", i, err)
		}
	}
	if _, err := w.commit(carol, asked, 0, []*person{anna}, nil); err != nil {
		t.Fatalf("anna asked to join and cannot be added: %v", err)
	}
	tablet := w.sibling(anna, "anna-tablet")
	w.fillWithStrangers(tablet, 2, 8)
	if err := w.inviteWith(anna, "own", tablet, []byte("welcome")); err != nil {
		t.Fatalf("anna cannot add her own tablet: %v", err)
	}
}

func TestBytesOfStrangersLeaveRoomForAFriend(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob, mallory, eve := w.register("anna"), w.register("bob"), w.register("mallory"), w.register("eve")
	w.befriend(bob, anna)
	big := make([]byte, 320<<10)
	for i := range 6 {
		if err := w.inviteWith(mallory, "big"+strconv.Itoa(i), anna, big); err != nil {
			t.Fatal(err)
		}
	}

	platformtest.Expect(t, w.inviteWith(eve, "big over", anna, big), connect.CodeResourceExhausted, "welcome_quota")
	if err := w.inviteWith(bob, "big friend", anna, big); err != nil {
		t.Fatalf("a friend cannot add anna: %v", err)
	}
}
