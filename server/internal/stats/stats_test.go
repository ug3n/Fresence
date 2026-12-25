package stats_test

import (
	"context"
	"errors"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgconn"
	"github.com/prometheus/client_golang/prometheus"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const cardsInABusyDay = 200

func TestBusyDayLeavesOneActivityPerKind(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	room := w.newRoom(alice)

	for seq := uint64(1); seq <= cardsInABusyDay; seq++ {
		if err := w.putCard(alice, room, seq); err != nil {
			t.Fatal(err)
		}
	}

	w.awaitKinds(alice, "card_updated")
	if got := w.kinds(alice)["card_updated"]; got != 1 {
		t.Fatalf("%d card_updated rows after %d updates in one day, want 1", got, cardsInABusyDay)
	}
}

func TestOpenStreamAloneCountsTheAccountAsSeen(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	if got := w.kinds(alice)["seen"]; got != 0 {
		t.Fatalf("seen before any authenticated call: %d", got)
	}

	w.openStream(alice)

	w.awaitKinds(alice, "seen")
}

func TestFailedActivityWriteDoesNotFailTheRequestAndIsCounted(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	if _, err := w.pool.Exec(t.Context(), "ALTER TABLE stats.activity ADD CONSTRAINT writes_fail CHECK (false)"); err != nil {
		t.Fatal(err)
	}
	alice := w.register("alice")
	room := w.newRoom(alice)

	if err := w.putCard(alice, room, 1); err != nil {
		t.Fatalf("card update failed because activity could not be written: %v", err)
	}

	platformtest.Eventually(t, "the failure in logs and metrics", func() bool {
		return len(w.app.Logs.Lines("stats_activity_write_failed")) > 0 && failures(t, w.registry, "write_failed") > 0
	})
	if got := w.count("SELECT count(*) FROM stats.activity"); got != 0 {
		t.Fatalf("%d activity rows despite the failing constraint", got)
	}
}

func failures(t *testing.T, registry *prometheus.Registry, reason string) float64 {
	t.Helper()
	families, err := registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range families {
		if f.GetName() != "fresence_activity_failures_total" {
			continue
		}
		for _, m := range f.GetMetric() {
			if m.GetLabel()[0].GetValue() == reason {
				return m.GetCounter().GetValue()
			}
		}
	}
	return 0
}

func TestEveryKindIsRecordedByItsUseCase(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	log := w.newRoom(alice)
	w.join(log, alice, bob)
	w.pairDevice(alice)
	if err := w.putCard(alice, log, 1); err != nil {
		t.Fatal(err)
	}
	photo := []byte("not really a photo")
	w.upload(alice, log.RoomID(), photo)

	w.awaitKinds(alice, "seen", "account_created", "device_paired", "room_created", "room_joined", "invite_created", "card_updated", "media_uploaded")
	w.awaitKinds(bob, "account_created", "room_joined")
	if got := w.kinds(bob)["invite_created"]; got != 0 {
		t.Fatalf("bob has %d invite_created rows, he never invited", got)
	}
}

func TestDailyStatsOfAFinishedDay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	log := w.newRoom(alice)
	w.join(log, alice, bob)
	photo := []byte("not really a photo")
	w.upload(alice, log.RoomID(), photo)
	w.awaitKinds(alice, "seen", "room_created", "invite_created", "media_uploaded")
	w.awaitKinds(bob, "room_joined")

	w.at(1, 3)
	w.run()

	var dau, wau, mau, newAccounts, accounts, rooms, mediaBytes int64
	err := w.pool.QueryRow(t.Context(),
		"SELECT dau, wau, mau, new_accounts, accounts_total, rooms_total, media_bytes FROM stats.daily_stats WHERE day = $1", day(0)).
		Scan(&dau, &wau, &mau, &newAccounts, &accounts, &rooms, &mediaBytes)
	if err != nil {
		t.Fatal(err)
	}
	got := []int64{dau, wau, mau, newAccounts, accounts, rooms, mediaBytes}
	want := []int64{2, 2, 2, 2, 2, 1, int64(len(photo))}
	if !slices.Equal(got, want) {
		t.Fatalf("dau, wau, mau, new_accounts, accounts_total, rooms_total, media_bytes: got %v, want %v", got, want)
	}
}

func TestAccountGroupIsNeitherARoomNorRoomActivity(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.createAccountGroup(alice)
	w.newRoom(bob)
	w.awaitKinds(bob, "room_created", "room_joined")

	got := w.kinds(alice)
	w.at(1, 3)
	w.run()
	var rooms int64
	if err := w.pool.QueryRow(t.Context(), "SELECT rooms_total FROM stats.daily_stats WHERE day = $1", day(0)).Scan(&rooms); err != nil {
		t.Fatal(err)
	}

	if got["room_created"] != 0 || got["room_joined"] != 0 || rooms != 1 {
		t.Fatalf("alice has %d room_created and %d room_joined rows with only her account group, rooms_total is %d, want 0 0 1",
			got["room_created"], got["room_joined"], rooms)
	}
}

func TestWritingAccountDataIsNotACardUpdate(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	own := w.createAccountGroup(alice)
	room := w.newRoom(bob)

	if err := w.putCard(alice, own, 1); err != nil {
		t.Fatal(err)
	}
	if err := w.putCard(bob, room, 1); err != nil {
		t.Fatal(err)
	}
	w.awaitKinds(bob, "card_updated")

	got := w.kinds(alice)["card_updated"]
	w.at(1, 3)
	w.run()
	var activated int64
	if err := w.pool.QueryRow(t.Context(), "SELECT activated_card FROM stats.daily_stats WHERE day = $1", day(0)).Scan(&activated); err != nil {
		t.Fatal(err)
	}

	if got != 0 || activated != 1 {
		t.Fatalf("alice has %d card_updated rows after only writing account data, activated_card is %d, want 0 1", got, activated)
	}
}

func TestAccountThatNeverUpdatesACardStopsAtTheThirdStep(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	log := w.newRoom(bob)
	w.pairDevice(alice)
	w.join(log, bob, alice)
	w.awaitKinds(alice, "account_created", "device_paired", "room_joined")
	w.awaitKinds(bob, "room_created", "invite_created")

	w.at(1, 1)
	w.run()

	var created, device, room, card int64
	err := w.pool.QueryRow(t.Context(),
		"SELECT new_accounts, activated_device, activated_room, activated_card FROM stats.daily_stats WHERE day = $1", day(0)).
		Scan(&created, &device, &room, &card)
	if err != nil {
		t.Fatal(err)
	}
	if created != 2 || device != 1 || room != 2 || card != 0 {
		t.Fatalf("new accounts, device, room (alice joined, bob created), card: got %d %d %d %d, want 2 1 2 0", created, device, room, card)
	}
	if w.kinds(alice)["card_updated"] != 0 {
		t.Fatal("alice never updated a card")
	}
}

func TestTwoReplicasWriteOneRowPerDay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.start()
	alice := w.register("alice")
	w.awaitKinds(alice, "account_created")
	w.at(1, 0)

	var wg sync.WaitGroup
	for _, r := range []*replica{w.replica, second} {
		wg.Go(func() {
			if err := r.rollup.Run(context.WithoutCancel(t.Context())); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()

	if got := w.count("SELECT count(*) FROM stats.daily_stats WHERE day = $1", day(0)); got != 1 {
		t.Fatalf("%d rows for the day, want 1", got)
	}
}

func TestDayFinishedWhileTheServerWasDownIsComputedAfterStart(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.at(0, 22)
	alice := w.register("alice")
	w.awaitKinds(alice, "account_created")
	if err := w.app.Stop(); err != nil {
		t.Fatal(err)
	}
	w.at(1, 2)

	w.replica = w.start()

	platformtest.Eventually(t, "the stats of the finished day", func() bool {
		return w.count("SELECT count(*) FROM stats.daily_stats WHERE day = $1", day(0)) == 1
	})
}

func TestRetentionOfACohortSurvivesPruningOfItsActivity(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.awaitKinds(alice, "account_created")
	w.awaitKinds(bob, "account_created")
	w.at(1, 10)
	w.signIn(alice)
	if _, err := w.rooms.ListRooms(w.as(alice), &roomsv1.ListRoomsRequest{}); err != nil {
		t.Fatal(err)
	}
	w.awaitKinds(alice, "seen")
	w.at(2, 1)
	w.run()
	before := w.cohorts()
	if len(before) == 0 || before[0].active != 1 {
		t.Fatalf("cohort of day 0 at offset 1: %v, want one active account", before)
	}

	w.at(420, 1)
	w.run()

	if got := w.count("SELECT count(*) FROM stats.activity WHERE day < $1", day(420-400)); got != 0 {
		t.Fatalf("%d activity rows older than 400 days", got)
	}
	if got := w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1", alice.actor.Account); got != 0 {
		t.Fatalf("%d activity rows of the cohort remain", got)
	}
	after := w.cohorts()
	if len(after) < len(before) || !slices.Equal(after[:len(before)], before) {
		t.Fatalf("cohorts changed after pruning: before %v, after %v", before, after[:len(before)])
	}
}

type cohort struct {
	signupDay time.Time
	offset    int
	active    int64
}

func (w *world) cohorts() []cohort {
	w.t.Helper()
	rows, err := w.pool.Query(w.t.Context(), "SELECT signup_day, day_offset, active FROM stats.cohorts WHERE active > 0 ORDER BY signup_day, day_offset")
	if err != nil {
		w.t.Fatal(err)
	}
	defer rows.Close()
	var out []cohort
	for rows.Next() {
		var c cohort
		if err := rows.Scan(&c.signupDay, &c.offset, &c.active); err != nil {
			w.t.Fatal(err)
		}
		out = append(out, c)
	}
	return out
}

func TestErasingAnAccountRemovesItsActivityAndKeepsPastStats(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.openStream(alice)
	w.awaitKinds(alice, "account_created", "seen")
	w.awaitKinds(bob, "account_created")
	w.at(1, 1)
	w.run()
	var statsBefore int64
	if err := w.pool.QueryRow(t.Context(), "SELECT dau FROM stats.daily_stats WHERE day = $1", day(0)).Scan(&statsBefore); err != nil {
		t.Fatal(err)
	}

	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}

	platformtest.Eventually(t, "no activity of the erased account", func() bool {
		return w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1", alice.actor.Account) == 0
	})
	var statsAfter int64
	if err := w.pool.QueryRow(t.Context(), "SELECT dau FROM stats.daily_stats WHERE day = $1", day(0)).Scan(&statsAfter); err != nil {
		t.Fatal(err)
	}
	if statsAfter != statsBefore || statsBefore != 2 {
		t.Fatalf("dau of the past day: before %d, after %d, want 2 both", statsBefore, statsAfter)
	}
	if w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1", bob.actor.Account) == 0 {
		t.Fatal("the activity of another account was deleted")
	}
}

func TestClosingAnAccountRemovesItsActivity(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	w.pairDevice(alice)
	w.awaitKinds(alice, "account_created", "device_paired")
	w.awaitKinds(bob, "account_created")

	w.closeAccount(alice)

	platformtest.Eventually(t, "no activity or activation of the closed account", func() bool {
		return w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1", alice.actor.Account) == 0 &&
			w.count("SELECT count(*) FROM stats.first_activation WHERE account_id = $1", alice.actor.Account) == 0
	})
	if w.count("SELECT count(*) FROM stats.accounts WHERE account_id = $1 AND erased_at IS NOT NULL", alice.actor.Account) != 1 {
		t.Fatal("the closed account is not marked erased, so a late write could record it again")
	}
	if w.count("SELECT count(*) FROM stats.activity WHERE account_id = $1", bob.actor.Account) == 0 {
		t.Fatal("the activity of another account was deleted")
	}
}

func TestDashboardRoleReadsStatsAndNothingElse(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	w.awaitKinds(alice, "account_created")
	w.at(1, 1)
	w.run()

	for _, tc := range []struct {
		table   string
		allowed bool
	}{
		{"stats.daily_stats", true},
		{"stats.cohorts", true},
		{"stats.activity", false},
		{"platform.outbox", false},
		{"identity.accounts", false},
	} {
		err := w.queryAsDashboard("SELECT count(*) FROM " + tc.table)
		switch {
		case tc.allowed && err != nil:
			t.Errorf("%s: dashboard role refused: %v", tc.table, err)
		case !tc.allowed && !isPermissionDenied(err):
			t.Errorf("%s: got %v, want permission denied", tc.table, err)
		}
	}
	if err := w.queryAsDashboard("DELETE FROM stats.daily_stats"); !isPermissionDenied(err) {
		t.Errorf("write to stats.daily_stats: got %v, want permission denied", err)
	}
}

func (w *world) queryAsDashboard(query string) error {
	w.t.Helper()
	tx, err := w.pool.Begin(w.t.Context())
	if err != nil {
		w.t.Fatal(err)
	}
	defer func() { _ = tx.Rollback(context.WithoutCancel(w.t.Context())) }()
	if _, err := tx.Exec(w.t.Context(), "SET LOCAL ROLE fresence_stats"); err != nil {
		w.t.Fatal(err)
	}
	_, err = tx.Exec(w.t.Context(), query)
	return err
}

func isPermissionDenied(err error) bool {
	var pgErr *pgconn.PgError
	return err != nil && errors.As(err, &pgErr) && pgErr.Code == "42501"
}
