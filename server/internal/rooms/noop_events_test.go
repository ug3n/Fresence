package rooms_test

import (
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5"
	"google.golang.org/protobuf/types/known/durationpb"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (w *world) registerInvite(p *person, group, invite []byte) error {
	_, err := w.rooms.RegisterInvite(w.as(p), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour)})
	return err
}

func (w *world) requestJoin(p *person, group, invite, request []byte) error {
	_, err := w.rooms.RequestJoin(w.as(p), &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: invite, RequestId: request,
		JoinerAccountId: p.actor.Account, JoinerDeviceKey: p.actor.Device(), Mac: make([]byte, 32),
	})
	return err
}

func id16(n byte) []byte {
	id := make([]byte, 16)
	id[0] = n
	return id
}

func TestARepeatedInviteOrJoinRequestAddsNoEvent(t *testing.T) {
	t.Parallel()
	var dsn string
	w := newWorldTuned(t, func(c *platform.Config) { dsn = c.DSN })
	author, joiner, other := w.register("author"), w.register("joiner"), w.register("other")
	group := w.newGroup(author, "room")
	db, err := pgx.Connect(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.Close(t.Context()) })
	// The relay deletes published rows, so the id sequence is what counts the events added.
	added := func(calls int, call func() error) int64 {
		t.Helper()
		last := func() (n int64) {
			t.Helper()
			if err := db.QueryRow(t.Context(), "SELECT last_value FROM platform.outbox_id_seq").Scan(&n); err != nil {
				t.Fatal(err)
			}
			return n
		}
		before := last()
		for range calls {
			if err := call(); err != nil {
				t.Fatal(err)
			}
		}
		return last() - before
	}
	expect := func(what string, want int64, calls int, call func() error) {
		t.Helper()
		if got := added(calls, call); got != want {
			t.Fatalf("%s: %d events from %d calls, want %d", what, got, calls, want)
		}
	}

	expect("one invite registered again and again", 1, 10, func() error { return w.registerInvite(author, group, id16(1)) })
	expect("one join request sent again and again", 1, 20, func() error { return w.requestJoin(joiner, group, id16(1), id16(1)) })
	expect("a request id another joiner holds", 0, 1, func() error { return w.requestJoin(other, group, id16(1), id16(1)) })
	expect("the joiner asking anew", 1, 1, func() error { return w.requestJoin(joiner, group, id16(1), id16(2)) })
}

func TestRoomSetupCallsOfOneDeviceAreRateLimited(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	author, joiner := w.register("author"), w.register("joiner")
	group := w.newGroup(author, "room")
	if err := w.registerInvite(author, group, id16(1)); err != nil {
		t.Fatal(err)
	}
	ask := func() error { return w.requestJoin(joiner, group, id16(1), id16(1)) }
	var err error
	calls := 0
	for ; calls < 1000 && err == nil; calls++ {
		err = ask()
	}
	wantRetryAfter(t, err)
	if calls < 30 {
		t.Fatalf("refused after %d calls, too few for a real client", calls)
	}
	_, err = w.rooms.CreateGroup(w.as(joiner), &roomsv1.CreateGroupRequest{GroupId: groupID("over")})
	wantRetryAfter(t, err)
	wantRetryAfter(t, w.registerInvite(joiner, group, id16(2)))
	if err := w.registerInvite(author, group, id16(3)); err != nil {
		t.Fatalf("another device pays for the joiner's calls: %v", err)
	}
	w.clock.Advance(time.Minute)
	if err := ask(); err != nil {
		t.Fatal(err)
	}
}

func TestAResentCommitIsRateLimited(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	author := w.register("author")
	group := w.newGroup(author, "room")
	w.mustCommit(author, group, 0, nil, nil)
	resend := func() error {
		_, err := w.commitNow(author, group, 0, nil, nil)
		return err
	}
	var err error
	calls := 0
	for ; calls < 1000 && err == nil; calls++ {
		err = resend()
	}
	wantRetryAfter(t, err)
	if calls < 10 {
		t.Fatalf("refused after %d resends, too few for a real client", calls)
	}
	w.clock.Advance(time.Second)
	if err := resend(); err != nil {
		t.Fatalf("a resend a commit gap later: %v", err)
	}
}

func wantRetryAfter(t *testing.T, err error) {
	t.Helper()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	ms := platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]
	if n, parseErr := strconv.Atoi(ms); parseErr != nil || n <= 0 {
		t.Fatalf("retry_after_ms %q, want a positive number", ms)
	}
}
