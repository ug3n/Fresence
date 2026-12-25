package rooms_test

import (
	"context"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestALongCleanupOfARevokedDeviceDoesNotHoldUpWelcomesOfOthers(t *testing.T) {
	t.Parallel()
	var dsn string
	w := newWorldTuned(t, func(c *platform.Config) { dsn = c.DSN })
	anna, bob, carol := w.register("anna"), w.register("bob"), w.register("carol")
	lost := w.sibling(anna, "lost")
	anna.head, anna.links = lost.head, lost.links
	room, other := w.newGroup(lost, "room"), w.newGroup(bob, "other")
	if err := w.registerInvite(lost, room, id16(1)); err != nil {
		t.Fatal(err)
	}
	connect := func() *pgx.Conn {
		t.Helper()
		conn, err := pgx.Connect(t.Context(), dsn)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { _ = conn.Close(context.Background()) })
		return conn
	}
	stall, err := connect().Begin(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if _, err := stall.Exec(t.Context(), "SELECT 1 FROM rooms.invites WHERE device_id = $1 FOR UPDATE", lost.actor.Device()); err != nil {
		t.Fatal(err)
	}

	w.revoke(anna, lost)
	watcher := connect()
	platformtest.Eventually(t, "the cleanup waits for the invite", func() bool {
		var n int
		err := watcher.QueryRow(t.Context(), "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").Scan(&n)
		return err == nil && n > 0
	})
	done := make(chan error, 1)
	go func() {
		_, err := w.commit(bob, other, 0, []*person{carol}, nil)
		done <- err
	}()

	select {
	case err := <-done:
		if err != nil {
			t.Error(err)
		}
	case <-time.After(5 * time.Second):
		t.Error("a Welcome in another room waits for the cleanup of a revoked device")
	}
	if err := stall.Rollback(t.Context()); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the invite of the revoked device is gone", func() bool {
		var n int
		err := watcher.QueryRow(t.Context(), "SELECT count(*) FROM rooms.invites").Scan(&n)
		return err == nil && n == 0
	})
}
