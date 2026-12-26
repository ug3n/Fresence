package rooms_test

import (
	"testing"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func (w *world) leaveGroup(p *person, group []byte) error {
	w.t.Helper()
	_, err := w.rooms.LeaveGroup(w.as(p), &roomsv1.LeaveGroupRequest{GroupId: group})
	return err
}

func TestARoomLeftByItsLastAccountStopsCountingTowardTheRoomLimit(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	phone := w.sibling(alice, "phone")
	left := w.newGroup(alice, "r0")
	w.mustCommit(alice, left, 0, []*person{phone}, nil)
	w.newGroup(alice, "r1")
	w.newGroup(alice, "r2")

	if err := w.leaveGroup(alice, left); err != nil {
		t.Fatal(err)
	}

	w.newGroup(alice, "r3")
	expectUnlinked(t, w.tryGroup(alice, "r4"), platform.LimitRooms)
	_, err := w.log(phone, left, 1)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")
	log, err := w.log(phone, left, 0)
	if err != nil || len(log.GetEntries()) != 1 {
		t.Fatalf("the other device reads %d entries up to the leave: %v", len(log.GetEntries()), err)
	}
}

func TestLeaveGroupTakesOnlyTheCallersAccountOut(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "r")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	if err := w.leaveGroup(bob, group); err != nil {
		t.Fatal(err)
	}

	if _, err := w.send(alice, group, 1, 1); err != nil {
		t.Fatalf("the account that stayed cannot write: %v", err)
	}
	_, err := w.send(bob, group, 1, 1)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")

	w.mustCommit(alice, group, 1, nil, []*person{bob})
	w.mustCommit(alice, group, 2, []*person{bob}, nil)
	if _, err := w.send(bob, group, 3, 1); err != nil {
		t.Fatalf("the account that was added again cannot write: %v", err)
	}
}

func TestTheAccountGroupCannotBeLeft(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	own := domain.AccountGroupID(alice.actor.Account)
	if _, err := w.rooms.CreateGroup(w.as(alice), &roomsv1.CreateGroupRequest{GroupId: own}); err != nil {
		t.Fatal(err)
	}

	platformtest.Expect(t, w.leaveGroup(alice, own), connect.CodeInvalidArgument, "malformed")
}
