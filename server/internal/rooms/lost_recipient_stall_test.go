package rooms_test

import (
	"context"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func TestACommitWaitingForItsRoomDoesNotHoldUpOthersBesideARevocation(t *testing.T) {
	t.Parallel()
	var dsn string
	w := newWorldTuned(t, func(c *platform.Config) { dsn = c.DSN })
	anna, bob, mallory, carol := w.register("anna"), w.register("bob"), w.register("mallory"), w.register("carol")
	lost := w.sibling(anna, "lost")
	anna.head, anna.links = lost.head, lost.links
	held, other := w.newGroup(mallory, "held"), w.newGroup(bob, "other")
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
	if _, err := stall.Exec(t.Context(), "SELECT 1 FROM rooms.groups WHERE id = $1 FOR UPDATE", held); err != nil {
		t.Fatal(err)
	}
	waiting := make(chan error, 1)
	go func() {
		_, err := w.commit(mallory, held, 0, []*person{carol}, nil)
		waiting <- err
	}()
	watcher := connect()
	platformtest.Eventually(t, "the commit waits for its room", func() bool {
		var n int
		err := watcher.QueryRow(t.Context(), "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").Scan(&n)
		return err == nil && n > 0
	})

	link := anna.actor.RevokeLink(t, lost.actor, anna.head+1, anna.links[len(anna.links)-1])
	if _, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(link)}); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the cleanup of the revoked device to end or to wait", func() bool {
		var cleaned int
		err := watcher.QueryRow(t.Context(), "SELECT count(*) FROM platform.inbox WHERE consumer = 'rooms_device_revoked'").Scan(&cleaned)
		var blocked int
		blockedErr := watcher.QueryRow(t.Context(), "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted AND database = (SELECT oid FROM pg_database WHERE datname = current_database())").Scan(&blocked)
		return err == nil && blockedErr == nil && cleaned+blocked > 0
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
	case <-time.After(10 * time.Second):
		t.Error("a commit in another room waits for the one that waits for its room")
	}
	if err := stall.Rollback(t.Context()); err != nil {
		t.Fatal(err)
	}
	if err := <-waiting; err != nil {
		t.Fatal(err)
	}
}
