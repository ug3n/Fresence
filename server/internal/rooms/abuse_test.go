package rooms_test

import (
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func TestWelcomesToMadeUpDevicesAreRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	ghost := &person{actor: testkit.NewActor(t, "ghost")}

	err := w.inviteWith(alice, "ghost", ghost, []byte("welcome"))

	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
}

func TestPendingWelcomesOfASenderDoNotFillTheServerAcrossRecipients(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{SenderWelcomeBytes: 1 << 20})
	alice, mallory := w.register("alice"), w.register("mallory")
	recipients := []*person{w.register("r0"), w.register("r1"), w.register("r2"), w.register("r3")}
	big := make([]byte, 320<<10)
	for i, to := range recipients[:3] {
		if err := w.inviteWith(mallory, "flood"+strconv.Itoa(i), to, big); err != nil {
			t.Fatal(err)
		}
	}

	platformtest.Expect(t, w.inviteWith(mallory, "flood-over", recipients[3], big), connect.CodeResourceExhausted, "welcome_quota")
	if err := w.inviteWith(alice, "other", recipients[3], big); err != nil {
		t.Fatalf("another sender is blocked: %v", err)
	}
	w.mustCommit(mallory, groupID("flood0"), 1, nil, []*person{recipients[0]})
	w.ackWelcomes(recipients[0], false)
	if err := w.inviteWith(mallory, "flood-again", recipients[3], big); err != nil {
		t.Fatalf("an acked Welcome frees the sender's bytes: %v", err)
	}
}

func TestPendingWelcomesCountAgainstTheServerCapOfRoomLogs(t *testing.T) {
	t.Parallel()
	w := newFullServer(t, 17*largeMessageBytes)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.sharedGroup(alice, bob, "welcomes")
	big := make([]byte, 320<<10)
	if err := w.inviteWith(alice, "first", carol, big); err != nil {
		t.Fatal(err)
	}

	expectServerFull(t, w.inviteWith(alice, "second", carol, big))
	w.mustCommit(alice, group, 1, nil, []*person{bob})
}

func TestAPendingRouteDoesNotOutliveItsWelcome(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.mustCommitUnjoined(alice, w.newGroup(alice, "unanswered"), 0, []*person{bob}, nil)

	w.expireLogs()
	w.signIn(bob)

	res, err := w.rooms.ListRooms(w.as(bob), &roomsv1.ListRoomsRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if n := len(res.GetRooms()); n != 0 {
		t.Fatalf("bob is still routed to %d rooms whose Welcome expired", n)
	}
}

func TestCreatingAndLeavingRoomsIsBoundedPerDay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	for i := range 50 {
		group := w.newGroup(alice, "churn"+strconv.Itoa(i))
		w.mustCommit(alice, group, 0, nil, []*person{alice})
	}
	create := func(label string) error {
		_, err := w.rooms.CreateGroup(w.as(alice), &roomsv1.CreateGroupRequest{GroupId: groupID(label)})
		return err
	}

	platformtest.Expect(t, create("churn-over"), connect.CodeResourceExhausted, "room_quota")
	own := w.createAccountGroup(alice)
	if _, err := w.send(alice, own, 0, mls.ContentApplication); err != nil {
		t.Fatalf("the account group is not a room: %v", err)
	}

	w.clock.Advance(25 * time.Hour)
	w.signIn(alice)
	if err := create("churn-next-day"); err != nil {
		t.Fatal(err)
	}
}
