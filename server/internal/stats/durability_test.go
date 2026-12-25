package stats_test

import (
	"context"
	"errors"
	"slices"
	"strconv"
	"testing"
	"time"

	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/stats"
)

const writeGateKey = 7_001

// stallActivityWrites makes the recorder worker wait inside the insert of an activation step until the returned
// release runs: the first device_paired write of an account stops on an advisory lock held by the test.
func (w *world) stallActivityWrites() (release func()) {
	w.t.Helper()
	for _, stmt := range []string{
		`CREATE FUNCTION stats.test_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN PERFORM pg_advisory_xact_lock(7001); RETURN NEW; END $$`,
		`CREATE TRIGGER test_gate BEFORE INSERT ON stats.first_activation FOR EACH ROW EXECUTE FUNCTION stats.test_gate()`,
	} {
		if _, err := w.pool.Exec(w.t.Context(), stmt); err != nil {
			w.t.Fatal(err)
		}
	}
	conn, err := w.pool.Acquire(w.t.Context())
	if err != nil {
		w.t.Fatal(err)
	}
	if _, err := conn.Exec(w.t.Context(), "SELECT pg_advisory_lock($1)", writeGateKey); err != nil {
		w.t.Fatal(err)
	}
	released := false
	release = func() {
		if released {
			return
		}
		released = true
		if _, err := conn.Exec(context.WithoutCancel(w.t.Context()), "SELECT pg_advisory_unlock($1)", writeGateKey); err != nil {
			w.t.Error(err)
		}
		conn.Release()
	}
	w.t.Cleanup(release)
	return release
}

func (w *world) awaitStalledWrite() {
	w.t.Helper()
	platformtest.Eventually(w.t, "a write waiting on the gate", func() bool {
		return w.count("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock' AND wait_event = 'advisory'") > 0
	})
}

func (w *world) listRooms(p *person) {
	w.t.Helper()
	if _, err := w.rooms.ListRooms(w.as(p), &roomsv1.ListRoomsRequest{}); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) awaitErased(p *person) {
	w.t.Helper()
	platformtest.Eventually(w.t, "the erasure of the account in stats", func() bool {
		return w.count("SELECT count(*) FROM stats.accounts WHERE account_id = $1 AND erased_at IS NOT NULL", p.actor.Account) == 1
	})
}

func (w *world) dailyRows() []string {
	w.t.Helper()
	rows, err := w.pool.Query(w.t.Context(),
		"SELECT day::text || ' ' || dau || ' ' || wau || ' ' || mau || ' ' || new_accounts || ' ' || activated_device || ' ' || activated_room || ' ' || activated_card FROM stats.daily_stats ORDER BY day")
	if err != nil {
		w.t.Fatal(err)
	}
	defer rows.Close()
	var out []string
	for rows.Next() {
		var line string
		if err := rows.Scan(&line); err != nil {
			w.t.Fatal(err)
		}
		out = append(out, line)
	}
	return out
}

func TestErasedAccountActivityDoesNotComeBackFromAQueuedWrite(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	for _, p := range []*person{alice, bob, carol} {
		w.awaitKinds(p, "account_created")
	}
	release := w.stallActivityWrites()
	w.pairDevice(bob)
	w.awaitStalledWrite()
	w.listRooms(alice)

	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}
	w.awaitErased(alice)
	release()
	w.listRooms(carol)
	w.awaitKinds(carol, "seen")

	if got := w.kinds(alice); len(got) != 0 {
		t.Fatalf("activity of the erased account came back from the queue: %v", got)
	}
}

func TestErasureLeavesComputedDailyStatsAndCohortsAfterARecompute(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.awaitKinds(alice, "account_created")
	w.awaitKinds(bob, "account_created")
	w.at(1, 10)
	w.signIn(alice)
	w.signIn(bob)
	w.listRooms(alice)
	w.listRooms(bob)
	w.awaitKinds(alice, "seen")
	w.awaitKinds(bob, "seen")
	w.at(2, 1)
	w.run()
	daysBefore, cohortsBefore := w.dailyRows(), w.cohorts()
	if len(cohortsBefore) == 0 || cohortsBefore[0].active != 2 {
		t.Fatalf("cohorts before the erasure: %v, want two active accounts", cohortsBefore)
	}

	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}
	w.awaitErased(alice)
	w.at(3, 1)
	w.run()

	daysAfter := w.dailyRows()
	if len(daysAfter) < len(daysBefore) || !slices.Equal(daysAfter[:len(daysBefore)], daysBefore) {
		t.Fatalf("daily stats changed after the erasure and a recompute:\nbefore %v\nafter  %v", daysBefore, daysAfter)
	}
	cohortsAfter := w.cohorts()
	if len(cohortsAfter) < len(cohortsBefore) || !slices.Equal(cohortsAfter[:len(cohortsBefore)], cohortsBefore) {
		t.Fatalf("cohorts changed after the erasure and a recompute: before %v, after %v", cohortsBefore, cohortsAfter)
	}
}

func TestEventDelayedPastMidnightCountsOnTheDayItWasCommitted(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	committed := day(0).Add(23*time.Hour + 59*time.Minute)
	w.clock.Set(committed)
	w.app.Bus.Down()
	alice := w.register("alice")
	w.at(1, 0)
	w.clock.Advance(time.Minute)

	w.app.Bus.Up()

	w.awaitKinds(alice, "account_created")
	var got time.Time
	err := w.pool.QueryRow(t.Context(), "SELECT day FROM stats.activity WHERE account_id = $1 AND kind = 'account_created'", alice.actor.Account).Scan(&got)
	if err != nil {
		t.Fatal(err)
	}
	if !got.Equal(day(0)) {
		t.Fatalf("account_created of an event committed at %s is on %s, want %s", committed, got.Format(time.DateOnly), day(0).Format(time.DateOnly))
	}
}

func TestStreamHeldAcrossMidnightCountsTheNewDay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.at(0, 23)
	alice := w.register("alice")
	w.openStream(alice)
	w.awaitKinds(alice, "seen")

	w.at(1, 1)

	platformtest.Eventually(t, "seen of the day after the stream opened", func() bool {
		return w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1 AND kind = 'seen' AND day = $2", alice.actor.Account, day(1)) == 1
	})
}

func TestFirstActivationIsNotCountedAgainAfterItsActivityWasPruned(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	w.pairDevice(alice)
	w.awaitKinds(alice, "device_paired")
	w.at(1, 1)
	w.run()
	w.at(420, 1)
	w.run()
	if got := w.kinds(alice)["device_paired"]; got != 0 {
		t.Fatalf("%d device_paired rows survived the pruning", got)
	}

	w.pairDevice(alice)
	w.awaitKinds(alice, "device_paired")
	w.at(421, 1)
	w.run()

	if got := w.count("SELECT coalesce(sum(activated_device), 0) FROM stats.daily_stats"); got != 1 {
		t.Fatalf("%d first device activations over the whole history, want 1", got)
	}
}

func TestErasureMarkIsForgottenAfterThirtyDays(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.awaitKinds(alice, "account_created")
	w.awaitKinds(bob, "account_created")
	w.at(1, 1)
	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}
	w.awaitErased(alice)

	w.at(30, 23)
	w.run()
	if got := w.count("SELECT count(*) FROM stats.accounts WHERE account_id = $1", alice.actor.Account); got != 1 {
		t.Fatal("the erasure mark is gone before 30 days")
	}

	w.at(31, 2)
	w.run()
	if got := w.count("SELECT count(*) FROM stats.accounts WHERE account_id = $1", alice.actor.Account); got != 0 {
		t.Fatal("the erasure mark outlived 30 days")
	}
	if got := w.count("SELECT count(*) FROM stats.accounts WHERE account_id = $1", bob.actor.Account); got != 1 {
		t.Fatal("pruning erasure marks removed a live account")
	}
}

func TestDailyRowsContinueWithZerosWhenNoActivityIsLeft(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	w.awaitKinds(alice, "account_created")
	w.at(1, 1)
	w.run()
	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}
	w.awaitErased(alice)

	w.at(4, 1)
	w.run()

	for offset := 1; offset <= 3; offset++ {
		if got := w.count("SELECT count(*) FROM stats.daily_stats WHERE day = $1 AND dau = 0", day(offset)); got != 1 {
			t.Fatalf("day %d has no zero row after the last activity was erased", offset)
		}
	}
	if got := w.count("SELECT dau FROM stats.daily_stats WHERE day = $1", day(0)); got != 1 {
		t.Fatalf("dau of the day of the erased account: %d, want 1", got)
	}
}

func TestShutdownAbandonsQueuedActivityWhenItsDeadlinePasses(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.awaitKinds(alice, "account_created")
	w.awaitKinds(bob, "account_created")
	w.stallActivityWrites()
	w.pairDevice(bob)
	w.awaitStalledWrite()
	w.listRooms(alice)
	w.listRooms(bob)

	started := time.Now()
	if err := w.app.StopWithin(500 * time.Millisecond); err != nil && !errors.Is(err, context.DeadlineExceeded) {
		t.Fatal(err)
	}

	if took := time.Since(started); took > 10*time.Second {
		t.Fatalf("shutdown took %s despite a 500ms deadline", took)
	}
	platformtest.Eventually(t, "the abandoned writes in metrics and logs", func() bool {
		return failures(t, w.registry, "abandoned") >= 2 && len(w.app.Logs.Lines("stats_activity_abandoned")) > 0
	})
}

func TestDroppedActivityIsLoggedOncePerInterval(t *testing.T) {
	t.Parallel()
	w := newWorldWith(t, []fx.Option{fx.Supply(&stats.Tuning{QueueSize: 1})})
	people := make([]*person, 5)
	for i := range people {
		people[i] = w.register("p" + strconv.Itoa(i))
		w.awaitKinds(people[i], "account_created")
	}
	w.stallActivityWrites()
	w.pairDevice(people[0])
	w.awaitStalledWrite()

	for _, p := range people[1:] {
		w.listRooms(p)
	}

	if got := failures(t, w.registry, "dropped"); got < 2 {
		t.Fatalf("%v dropped writes counted, want at least 2", got)
	}
	if got := len(w.app.Logs.Lines("stats_activity_dropped")); got != 1 {
		t.Fatalf("%d stats_activity_dropped lines for drops within a minute, want 1", got)
	}
}
