package rooms_test

import (
	"context"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
)

func newCappedWorld(t *testing.T, caps rooms.Tuning) *world {
	t.Helper()
	return newWorld(t, fx.Supply(&caps))
}

func expectLogFull(t *testing.T, err error) {
	t.Helper()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "room_log_quota")
}

// sharedGroup is a room of two accounts after one commit, so its head is 1 and its epoch 1.
func (w *world) sharedGroup(creator, other *person, label string) []byte {
	w.t.Helper()
	group := w.newGroup(creator, label)
	w.mustCommit(creator, group, 0, []*person{other}, nil)
	return group
}

func (w *world) mustSend(p *person, group []byte, n int) {
	w.t.Helper()
	for range n {
		w.clock.Advance(time.Second)
		if _, err := w.send(p, group, 1, mls.ContentApplication); err != nil {
			w.t.Fatal(err)
		}
	}
}

func TestLogOfASharedRoomStopsAtItsEntryCap(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 5})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "entries")
	w.mustSend(alice, group, 4)

	_, err := w.send(bob, group, 1, mls.ContentApplication)

	expectLogFull(t, err)
}

func TestLogOfASharedRoomStopsAtItsByteCap(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "bytes")
	for range 3 {
		if err := w.sendLarge(alice, group, 1); err != nil {
			t.Fatal(err)
		}
	}

	expectLogFull(t, w.sendLarge(bob, group, 1))
	w.mustSend(bob, group, 1)
}

func TestExpiredEntriesFreeTheCapOfARoomLog(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 5, GroupLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "expiry")
	for range 3 {
		if err := w.sendLarge(alice, group, 1); err != nil {
			t.Fatal(err)
		}
	}
	w.mustSend(alice, group, 1)

	w.expireLogs()
	w.signIn(alice)

	for range 3 {
		if err := w.sendLarge(alice, group, 1); err != nil {
			t.Fatal(err)
		}
	}
	w.mustSend(alice, group, 2)
	_, err := w.send(alice, group, 1, mls.ContentApplication)
	expectLogFull(t, err)
}

func TestRoomsOfOneCreatorShareTheAccountLogCap(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{AccountLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	first, second := w.sharedGroup(alice, bob, "first"), w.sharedGroup(alice, bob, "second")
	for _, group := range [][]byte{first, first, second} {
		if err := w.sendLarge(bob, group, 1); err != nil {
			t.Fatal(err)
		}
	}

	expectLogFull(t, w.sendLarge(bob, second, 1))

	own := w.sharedGroup(bob, alice, "own")
	if err := w.sendLarge(bob, own, 1); err != nil {
		t.Fatalf("a room of another creator is bound by this one: %v", err)
	}
}

func TestMemberCanBeRemovedFromAFullRoomUntilTheCommitReserveIsSpent(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 3, CommitReserveEvents: 1})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "full")
	w.mustSend(bob, group, 2)

	w.mustCommit(alice, group, 1, nil, []*person{bob})

	_, err := w.commit(alice, group, 2, nil, nil)
	expectLogFull(t, err)
}

func TestAccountGroupLogGrowsPastItsByteCap(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{AccountGroupLogBytes: 3 * largeMessageBytes})
	alice := w.register("alice")
	group := w.createAccountGroup(alice)
	for range 3 {
		if err := w.sendLarge(alice, group, 0); err != nil {
			t.Fatal(err)
		}
	}

	platformtest.Expect(t, w.sendLarge(alice, group, 0), connect.CodeResourceExhausted, "account_log_quota")
	_, err := w.send(alice, group, 0, mls.ContentApplication)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "account_log_quota")
	w.mustCommit(alice, group, 0, nil, nil)
}

func expectAccountFull(t *testing.T, err error) {
	t.Helper()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "account_log_quota")
}

func TestAccountGroupIsBoundByTheBudgetOfItsAccountAndNotByTheCapOfARoom(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 2, AccountLogBytes: largeMessageBytes})
	alice := w.register("alice")
	group := w.createAccountGroup(alice)

	if err := w.messages(alice, group, 5); err != nil {
		t.Fatal(err)
	}
	expectAccountFull(t, w.sendLarge(alice, group, 0))
}

func TestRoomsTheAccountGroupAndPendingWelcomesShareOneBudget(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{AccountLogBytes: 3*largeMessageBytes + 4096})
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	room, own := w.newGroup(alice, "room"), w.createAccountGroup(alice)
	for _, group := range [][]byte{room, own} {
		if err := w.sendLarge(alice, group, 0); err != nil {
			t.Fatal(err)
		}
	}
	if err := w.commitLarge(alice, room, 0, []*person{bob}); err != nil {
		t.Fatal(err)
	}

	expectLogFull(t, w.sendLarge(alice, room, 1))
	expectAccountFull(t, w.sendLarge(alice, own, 0))
	expectAccountFull(t, w.commitLarge(alice, room, 1, []*person{carol}))

	w.ackWelcomes(bob, true)
	if err := w.sendLarge(alice, room, 1); err != nil {
		t.Fatalf("after the Welcome is gone: %v", err)
	}
}

func TestAnAccountWithAFullBudgetRemovesItsOwnDevice(t *testing.T) {
	t.Parallel()
	const filler = 1000
	w := newCappedWorld(t, rooms.Tuning{AccountLogBytes: commitBytes + filler, CommitReserveBytes: 1})
	alice := w.register("alice")
	lost := w.sibling(alice, "lost")
	group := w.createAccountGroup(alice)
	w.mustCommit(alice, group, 0, []*person{lost}, nil)
	if err := w.sendSlot(alice, group, 1, slotOf("filler"), filler); err != nil {
		t.Fatal(err)
	}
	_, err := w.commit(alice, group, 1, nil, nil)
	expectAccountFull(t, err)

	w.mustCommit(alice, group, 1, nil, []*person{lost})
}

// commitBytes is what the commit of sharedGroup adds to the logs.
var commitBytes = int64(len(privateMessage(groupID(""), 0, mls.ContentCommit)))

func newFullServer(t *testing.T, limit int64, extra ...fx.Option) *world {
	t.Helper()
	return newWorldTuned(t, func(c *platform.Config) { c.RoomLogTotalLimit = limit }, extra...)
}

func expectServerFull(t *testing.T, err error) {
	t.Helper()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "room_log_server_quota")
}

func TestTheShareOfAnAccountShrinksAsOthersFillTheServerUntilTheLogsExpire(t *testing.T) {
	t.Parallel()
	w := newFullServer(t, 35*largeMessageBytes/2)
	alice, bob := w.register("alice"), w.register("bob")
	first, second := w.sharedGroup(alice, bob, "first"), w.sharedGroup(bob, alice, "second")
	fill := func() {
		t.Helper()
		if err := w.sendLarge(alice, first, 1); err != nil {
			t.Fatal(err)
		}
		w.mustSend(alice, first, 1)
		if err := w.sendLarge(bob, second, 1); err != nil {
			t.Fatalf("the share of another account: %v", err)
		}
	}
	fill()

	_, err := w.send(alice, first, 1, mls.ContentApplication)
	expectServerFull(t, err)

	w.expireLogs()
	w.signIn(alice)
	w.signIn(bob)

	fill()
}

func TestARoomWithoutACreatorIsBoundByTheServerCapAlone(t *testing.T) {
	t.Parallel()
	var dsn string
	w := newWorldTuned(t, func(c *platform.Config) {
		c.RoomLogTotalLimit = 2 * largeMessageBytes
		dsn = c.DSN
	})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "old")
	expectServerFull(t, w.sendLarge(alice, group, 1))
	conn, err := pgx.Connect(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close(context.Background()) })
	if _, err := conn.Exec(t.Context(), "UPDATE rooms.groups SET creator_account = NULL WHERE id = $1", group); err != nil {
		t.Fatal(err)
	}

	if err := w.sendLarge(alice, group, 1); err != nil {
		t.Fatal(err)
	}

	expectServerFull(t, w.sendLarge(alice, group, 1))
}

func TestOnlyASmallCommitThatRemovesADevicePassesAFullServer(t *testing.T) {
	t.Parallel()
	w := newFullServer(t, 17*largeMessageBytes)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.sharedGroup(alice, bob, "full")
	if err := w.sendLarge(alice, group, 1); err != nil {
		t.Fatal(err)
	}

	_, err := w.commit(alice, group, 1, nil, nil)
	expectServerFull(t, err)
	_, err = w.commit(alice, group, 1, []*person{carol}, []*person{bob})
	expectServerFull(t, err)
	large := privateMessage(group, 1, mls.ContentCommit)
	large = append(large, make([]byte, 64<<10+1-len(large))...)
	w.clock.Advance(2 * time.Second)
	_, err = w.rooms.SendCommit(w.as(alice), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 1, Commit: large, Meta: &roomsv1.Meta{Removed: []*roomsv1.DeviceRef{bob.ref()}},
	})
	expectServerFull(t, err)

	w.mustCommit(alice, group, 1, nil, []*person{bob})

	_, err = w.commit(alice, group, 2, nil, []*person{bob})
	expectServerFull(t, err)
}

func TestTheGaugesShowTheStoredLogBytesAndTheServerCap(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name  string
		limit int64
	}{{"capped", 16 << 20}, {"uncapped", 0}} {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			var registry *prometheus.Registry
			w := newFullServer(t, tc.limit, fx.Populate(&registry))
			gauge := func(name string) (float64, bool) { return platformtest.Sample(t, registry, name, nil) }
			if got, ok := gauge("fresence_room_log_stored_bytes"); !ok || got != 0 {
				t.Fatalf("stored bytes of an empty server: %v %t, want 0", got, ok)
			}
			alice, bob := w.register("alice"), w.register("bob")
			group := w.sharedGroup(alice, bob, "gauges")
			if err := w.sendLarge(alice, group, 1); err != nil {
				t.Fatal(err)
			}

			if got, ok := gauge("fresence_room_log_stored_bytes"); !ok || got != float64(commitBytes+largeMessageBytes) {
				t.Fatalf("stored bytes after a commit and a message: %v %t", got, ok)
			}
			if got, ok := gauge("fresence_room_log_total_limit_bytes"); ok != (tc.limit > 0) || got != float64(tc.limit) {
				t.Fatalf("the cap gauge: %v %t, want it only with a cap, at %d", got, ok, tc.limit)
			}
		})
	}
}
