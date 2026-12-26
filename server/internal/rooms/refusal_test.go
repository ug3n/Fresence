package rooms_test

import (
	"bytes"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/types/known/durationpb"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func requestID(n byte) []byte { return append(make([]byte, 15), n) }

func (w *world) invite(by *person, group []byte) {
	w.t.Helper()
	_, err := w.rooms.RegisterInvite(w.as(by), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: requestID(1), Lifetime: durationpb.New(time.Hour)})
	if err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) ask(who *person, group []byte, request byte) {
	w.t.Helper()
	_, err := w.rooms.RequestJoin(w.as(who), &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: requestID(1), RequestId: requestID(request),
		JoinerAccountId: who.actor.Account, JoinerDeviceKey: who.actor.Device(), Mac: make([]byte, 32),
	})
	if err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) refuse(by *person, group []byte, invite, request byte) error {
	w.t.Helper()
	_, err := w.rooms.RefuseJoin(w.as(by), &roomsv1.RefuseJoinRequest{GroupId: group, InviteId: requestID(invite), RequestId: requestID(request)})
	return err
}

func (w *world) expectRefusals(who *person, group []byte, requests ...byte) {
	w.t.Helper()
	got, err := w.rooms.GetWelcomes(w.as(who), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	if len(got.GetRefusals()) != len(requests) {
		w.t.Fatalf("refusals %v, want requests %v", got.GetRefusals(), requests)
	}
	for i, r := range got.GetRefusals() {
		if !bytes.Equal(r.GetGroupId(), group) || !bytes.Equal(r.GetRequestId(), requestID(requests[i])) {
			w.t.Fatalf("refusal %v, want request %d of the group", r, requests[i])
		}
	}
}

func (w *world) expectWaiting(by *person, requests int) {
	w.t.Helper()
	got, err := w.rooms.ListJoinRequests(w.as(by), &roomsv1.ListJoinRequestsRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	if len(got.GetRequests()) != requests {
		w.t.Fatalf("%d requests wait, want %d", len(got.GetRequests()), requests)
	}
}

func TestARefusalReachesOnlyTheRefusedJoiner(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol, dave := w.register("alice"), w.register("bob"), w.register("carol"), w.register("dave")
	group := w.newGroup(alice, "no1")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.invite(alice, group)
	w.ask(carol, group, 1)
	w.ask(dave, group, 2)

	if err := w.refuse(alice, group, 1, 1); err != nil {
		t.Fatal(err)
	}

	w.expectRefusals(carol, group, 1)
	w.expectRefusals(dave, group)
	w.expectRefusals(bob, group)
	w.expectRefusals(alice, group)
	w.expectWaiting(alice, 1)
	platformtest.Expect(t, w.refuse(alice, group, 1, 1), connect.CodeNotFound, "invite_not_found")
}

func TestOnlyTheDeviceThatRegisteredTheInviteRefusesItsRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol, eve := w.register("alice"), w.register("bob"), w.register("carol"), w.register("eve")
	tablet := w.sibling(alice, "alice-tablet")
	group := w.newGroup(alice, "no2")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.invite(alice, group)
	w.ask(carol, group, 1)

	for _, other := range []*person{eve, bob, carol, tablet} {
		platformtest.Expect(t, w.refuse(other, group, 1, 1), connect.CodeNotFound, "invite_not_found")
		_, err := w.rooms.RevokeInvite(w.as(other), &roomsv1.RevokeInviteRequest{GroupId: group, InviteId: requestID(1)})
		platformtest.Expect(t, err, connect.CodeNotFound, "invite_not_found")
	}
	platformtest.Expect(t, w.refuse(eve, group, 9, 1), connect.CodeNotFound, "invite_not_found")

	w.expectRefusals(carol, group)
	w.expectWaiting(alice, 1)
}

func TestAnInviterRemovedFromTheGroupStillRefuses(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "no3")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.invite(bob, group)
	w.ask(carol, group, 1)
	w.mustCommit(alice, group, 1, nil, []*person{bob})

	if err := w.refuse(bob, group, 1, 1); err != nil {
		t.Fatal(err)
	}

	w.expectRefusals(carol, group, 1)
}

func TestRevokingAnInviteRefusesTheWaitingRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol, dave := w.register("alice"), w.register("carol"), w.register("dave")
	group := w.newGroup(alice, "no4")
	w.invite(alice, group)
	w.ask(carol, group, 1)
	w.ask(dave, group, 2)

	if _, err := w.rooms.RevokeInvite(w.as(alice), &roomsv1.RevokeInviteRequest{GroupId: group, InviteId: requestID(1)}); err != nil {
		t.Fatal(err)
	}

	w.expectRefusals(carol, group, 1)
	w.expectRefusals(dave, group, 2)
	w.expectWaiting(alice, 0)
}

func TestAnExpiredInviteRefusesTheWaitingRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol, dave := w.register("alice"), w.register("carol"), w.register("dave")
	group := w.newGroup(alice, "no8")
	w.invite(alice, group)
	w.ask(carol, group, 1)
	w.ask(dave, group, 2)

	w.clock.Advance(time.Hour + time.Second)
	if err := w.janitor.Sweep(t.Context()); err != nil {
		t.Fatal(err)
	}

	w.expectRefusals(carol, group, 1)
	w.expectRefusals(dave, group, 2)
}

func TestAWelcomedDeviceIsNotRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol := w.register("alice"), w.register("carol")
	group := w.newGroup(alice, "no5")
	w.invite(alice, group)
	w.ask(carol, group, 1)

	w.mustCommitUnjoined(alice, group, 0, []*person{carol}, nil)
	w.expectWaiting(alice, 0)
	if _, err := w.rooms.RevokeInvite(w.as(alice), &roomsv1.RevokeInviteRequest{GroupId: group, InviteId: requestID(1)}); err != nil {
		t.Fatal(err)
	}

	w.expectRefusals(carol, group)
}

func TestAWelcomeOrANewRequestClearsTheEarlierRefusal(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol, dave := w.register("alice"), w.register("carol"), w.register("dave")
	group := w.newGroup(alice, "no6")
	w.invite(alice, group)
	w.ask(carol, group, 1)
	w.ask(dave, group, 2)
	for _, request := range []byte{1, 2} {
		if err := w.refuse(alice, group, 1, request); err != nil {
			t.Fatal(err)
		}
	}

	w.ask(carol, group, 3)
	w.mustCommitUnjoined(alice, group, 0, []*person{dave}, nil)

	w.expectRefusals(carol, group)
	w.expectRefusals(dave, group)
}

func TestRefusalsExpireAfterNinetyDays(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol := w.register("alice"), w.register("carol")
	group := w.newGroup(alice, "no7")
	w.invite(alice, group)
	w.ask(carol, group, 1)
	if err := w.refuse(alice, group, 1, 1); err != nil {
		t.Fatal(err)
	}

	w.clock.Advance(91 * 24 * time.Hour)
	if err := w.janitor.Sweep(t.Context()); err != nil {
		t.Fatal(err)
	}
	w.signIn(carol)

	w.expectRefusals(carol, group)
}
