package rooms_test

import (
	"crypto/sha256"
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	unlinkedRoomLimit     = 3
	unlinkedSoloLogEvents = 64
)

func enforceTiers(c *platform.Config) { c.EnforceTiers = true }

func expectUnlinked(t *testing.T, err error, limit string) {
	t.Helper()
	platformtest.Expect(t, err, connect.CodePermissionDenied, "account_unlinked")
	if got := platformtest.ErrorInfo(err).GetMetadata()["limit"]; got != limit {
		t.Fatalf("limit in the error metadata = %q, want %q", got, limit)
	}
}

func (w *world) tryGroup(p *person, label string) error {
	w.t.Helper()
	_, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: groupID(label)})
	return err
}

func (w *world) roomCount(p *person) int {
	w.t.Helper()
	res, err := w.rooms.ListRooms(w.as(p), &roomsv1.ListRoomsRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	return len(res.GetRooms())
}

func (w *world) messages(p *person, group []byte, n int) error {
	w.t.Helper()
	for range n {
		w.clock.Advance(time.Second)
		if _, err := w.send(p, group, 0, mls.ContentApplication); err != nil {
			return err
		}
	}
	return nil
}

func (w *world) expireLogs() {
	w.t.Helper()
	w.clock.Advance(91 * 24 * time.Hour)
	if err := w.janitor.Sweep(w.t.Context()); err != nil {
		w.t.Fatal(err)
	}
}

func TestUnlinkedAccountCreatesThreeRoomsThenLinkedOneCreatesMore(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	first := w.newGroup(alice, "r0")
	w.newGroup(alice, "r1")
	w.newGroup(alice, "r2")

	expectUnlinked(t, w.tryGroup(alice, "r3"), platform.LimitRooms)

	w.mustCommit(alice, first, 0, []*person{bob}, nil)
	platformtest.Eventually(t, "the fourth room passes once the account is linked", func() bool {
		w.clock.Advance(31 * time.Second)
		return w.tryGroup(alice, "r3") == nil
	})
}

func TestUnlinkedAccountAtTheRoomLimitCanStillBeAddedToARoom(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	busy, other := w.register("busy"), w.register("other")
	for i := range unlinkedRoomLimit {
		w.newGroup(busy, "b"+strconv.Itoa(i))
	}
	group := w.newGroup(other, "joined")

	w.mustCommit(other, group, 0, []*person{busy}, nil)

	if got := w.roomCount(busy); got != unlinkedRoomLimit+1 {
		t.Fatalf("account is in %d rooms, want %d", got, unlinkedRoomLimit+1)
	}
}

func TestSoloRoomLogOfAnUnlinkedAccountStopsAtSixtyFourEntries(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	group := w.newGroup(alice, "solo")

	if err := w.messages(alice, group, unlinkedSoloLogEvents); err != nil {
		t.Fatal(err)
	}
	w.clock.Advance(time.Second)
	_, err := w.send(alice, group, 0, mls.ContentApplication)

	expectUnlinked(t, err, platform.LimitRoomLog)
}

func TestRoomLogPassesTheSoloLimitOnceAnotherAccountIsInTheRoom(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "pair")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	head := uint64(1)

	for range unlinkedSoloLogEvents + 10 {
		w.clock.Advance(time.Second)
		if _, err := w.send(alice, group, head, mls.ContentApplication); err != nil {
			t.Fatalf("a room of two stays bound by the solo limit: %v", err)
		}
	}
}

func TestUnlinkedAccountKeepsTheLinkedRoomLimitsWhenTiersAreNotEnforced(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	for i := range unlinkedRoomLimit + 1 {
		w.newGroup(alice, "n"+strconv.Itoa(i))
	}
	group := w.newGroup(alice, "solo")

	if err := w.messages(alice, group, unlinkedSoloLogEvents+5); err != nil {
		t.Fatal(err)
	}
}

func TestDummyWelcomeDoesNotLiftTheSoloLogLimit(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "dummy")
	if err := w.messages(alice, group, unlinkedSoloLogEvents); err != nil {
		t.Fatal(err)
	}
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)

	w.clock.Advance(time.Second)
	_, err := w.send(alice, group, 1, mls.ContentApplication)

	expectUnlinked(t, err, platform.LimitRoomLog)
}

func accountGroupOf(p *person) []byte {
	id := sha256.Sum256(append([]byte("fresence/account-group"), p.actor.Account...))
	return id[:]
}

func (w *world) createAccountGroup(p *person) []byte {
	w.t.Helper()
	group := accountGroupOf(p)
	if _, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: group}); err != nil {
		w.t.Fatal(err)
	}
	return group
}

func TestAccountGroupIsNotCountedInTheRoomLimit(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	w.createAccountGroup(alice)
	for i := range unlinkedRoomLimit {
		if err := w.tryGroup(alice, "r"+strconv.Itoa(i)); err != nil {
			t.Fatalf("room %d refused next to the account group: %v", i, err)
		}
	}
}

func TestAccountGroupCreatedAtTheRoomLimitIsNotRefused(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	for i := range unlinkedRoomLimit {
		w.newGroup(alice, "r"+strconv.Itoa(i))
	}
	w.createAccountGroup(alice)
}

func TestAccountGroupIsNotCappedByTheSoloLog(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	group := w.createAccountGroup(alice)

	if err := w.messages(alice, group, unlinkedSoloLogEvents+10); err != nil {
		t.Fatalf("account edits stopped at the solo log cap: %v", err)
	}
}

func TestAccountEditsStopAtTheLogCapAndGoOnAfterOldEntriesExpire(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.createAccountGroup(alice)

	err := w.messages(alice, group, 2001)

	platformtest.Expect(t, err, connect.CodeResourceExhausted, "account_log_quota")

	w.expireLogs()
	w.signIn(alice)
	if err := w.messages(alice, group, 1); err != nil {
		t.Fatalf("the account log is empty but edits are refused: %v", err)
	}
}

func TestASoloRoomTakesMessagesAgainAfterOldEntriesExpire(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	group := w.newGroup(alice, "solo")
	err := w.messages(alice, group, unlinkedSoloLogEvents+1)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "account_unlinked")

	w.expireLogs()
	w.signIn(alice)

	if err := w.messages(alice, group, 1); err != nil {
		t.Fatalf("the room's log is empty but messages are refused: %v", err)
	}
}

func TestStrangerCannotTakeAnotherAccountsAccountGroup(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, mallory := w.register("alice"), w.register("mallory")

	_, err := w.rooms.CreateGroup(w.as(mallory), &roomsv1.CreateGroupRequest{GroupId: accountGroupOf(alice)})

	platformtest.Expect(t, err, connect.CodePermissionDenied, "malformed")
	w.createAccountGroup(alice)
}

func TestAccountGroupRefusesADeviceOfAnotherAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.createAccountGroup(alice)

	_, err := w.commit(alice, group, 0, []*person{bob}, nil)

	platformtest.Expect(t, err, connect.CodePermissionDenied, "malformed")
}

func TestAccountGroupTakesASiblingDeviceOfTheSameAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	phone := w.sibling(alice, "phone")
	group := w.createAccountGroup(alice)

	w.mustCommit(alice, group, 0, []*person{phone}, nil)
}
