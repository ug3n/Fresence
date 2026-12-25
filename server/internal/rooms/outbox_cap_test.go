package rooms_test

import (
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
)

func TestAFullOutboxRefusesMessagesUntilItDrains(t *testing.T) {
	t.Parallel()
	const limit = 20
	w := newCappedWorld(t, rooms.Tuning{OutboxCap: limit})
	alice := w.register("alice")
	room := w.newGroup(alice, "room")
	send := func() error {
		// Past the age of the number the cap was last checked against.
		w.clock.Advance(time.Second)
		_, err := w.send(alice, room, 0, mls.ContentApplication)
		return err
	}
	w.app.Bus.Hang()

	var err error
	sent := 0
	for ; sent <= 2*limit; sent++ {
		if err = send(); err != nil {
			break
		}
	}
	if err == nil {
		t.Fatalf("%d messages passed an outbox capped at %d rows", sent, limit)
	}
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	if got := platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]; got != "30000" {
		t.Fatalf("retry_after_ms = %s, want 30000", got)
	}

	if _, err := w.send(alice, room, 0, mls.ContentProposal); err != nil {
		t.Fatalf("a proposal past the cap: %v", err)
	}
	if _, err := w.commit(alice, room, 0, nil, nil); err != nil {
		t.Fatalf("a commit past the cap: %v", err)
	}

	w.app.Bus.Up()
	deadline := time.Now().Add(30 * time.Second)
	for {
		w.clock.Advance(time.Second)
		_, err := w.send(alice, room, 1, mls.ContentApplication)
		if err == nil {
			return
		}
		platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
		if time.Now().After(deadline) {
			t.Fatal("messages still refused after the outbox drained")
		}
		time.Sleep(50 * time.Millisecond)
	}
}
