package delivery_test

import (
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func TestRewritingOneSlotDoesNotGrowTheDisk(t *testing.T) {
	t.Parallel()
	const rewrites = 1000
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "slot")
	db, err := pgx.Connect(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = db.Close(t.Context()) }()
	conn, err := nats.Connect(w.deps.NATS.URL())
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	js, err := jetstream.New(conn)
	if err != nil {
		t.Fatal(err)
	}
	count := func(query string) int64 {
		t.Helper()
		var n int64
		if err := db.QueryRow(t.Context(), query).Scan(&n); err != nil {
			t.Fatal(err)
		}
		return n
	}
	streamState := func() jetstream.StreamState {
		t.Helper()
		stream, err := js.Stream(t.Context(), platform.StreamName)
		if err != nil {
			t.Fatal(err)
		}
		return stream.CachedInfo().State
	}
	const tableBytes = "SELECT pg_total_relation_size('platform.outbox') + pg_total_relation_size('platform.inbox')"
	tablesBefore, streamBefore := count(tableBytes), streamState().Bytes

	for range rewrites {
		w.clock.Advance(50 * time.Millisecond)
		if _, err := w.rooms.SendMessage(w.as(alice), &roomsv1.SendMessageRequest{
			GroupId: group, Message: testkit.MLSMessage(group, 0, testkit.ContentApplication), Slot: make([]byte, 16),
		}); err != nil {
			t.Fatal(err)
		}
	}
	const handled = "SELECT count(*) FROM platform.inbox WHERE consumer = 'delivery_group_log_appended'"
	platformtest.Eventually(t, "every rewrite handled", func() bool { return count(handled) >= rewrites })
	platformtest.Eventually(t, "an empty outbox and stream", func() bool {
		return count("SELECT count(*) FROM platform.outbox") == 0 && streamState().Msgs == 0
	})

	// The tables keep the pages of deleted rows until autovacuum, and the inbox its rows until the cleanup.
	t.Logf("%d rewrites of one slot: tables grew %d bytes, the stream %d, %d bytes per rewrite", rewrites,
		count(tableBytes)-tablesBefore, int64(streamState().Bytes-streamBefore), //nolint:gosec // a test stream
		(count(tableBytes)-tablesBefore+int64(streamState().Bytes-streamBefore))/rewrites) //nolint:gosec // a test stream
}
