package rooms_test

import (
	"context"
	"fmt"
	"sync"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const hugeCap = 6 << 30

func TestASendStillOpenDoesNotHoldUpTheOthersUnderTheServerCap(t *testing.T) {
	t.Parallel()
	var dsn string
	w := newWorldTuned(t, func(c *platform.Config) {
		c.RoomLogTotalLimit = hugeCap
		c.DSN += "&lock_timeout=60s&statement_timeout=60s"
		dsn = c.DSN
	})
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group, other := w.sharedGroup(alice, bob, "held"), w.newGroup(carol, "other")
	connect := func() *pgx.Conn {
		t.Helper()
		conn, err := pgx.Connect(t.Context(), dsn)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { _ = conn.Close(context.Background()) })
		return conn
	}
	watcher := connect()
	// The removal waits for bob's route row after its entry is stored and counted.
	stall, err := connect().Begin(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if _, err := stall.Exec(t.Context(), "SELECT 1 FROM rooms.routes WHERE group_id = $1 AND device_id = $2 FOR UPDATE", group, bob.actor.Device()); err != nil {
		t.Fatal(err)
	}
	held := make(chan error, 1)
	go func() {
		_, err := w.commit(alice, group, 1, nil, []*person{bob})
		held <- err
	}()
	platformtest.Eventually(t, "the removal waits for the route row", func() bool {
		var n int
		err := watcher.QueryRow(t.Context(), "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").Scan(&n)
		return err == nil && n > 0
	})

	ctx, cancel := context.WithTimeout(w.as(carol), 30*time.Second)
	defer cancel()
	_, err = w.rooms.SendMessage(ctx, &roomsv1.SendMessageRequest{GroupId: other, Message: privateMessage(other, 0, mls.ContentApplication)})
	if err != nil {
		t.Fatalf("a send in another room waits for one still open: %v", err)
	}
	select {
	case err := <-held:
		t.Fatalf("the removal was not held open: %v", err)
	default:
	}
	if err := stall.Rollback(t.Context()); err != nil {
		t.Fatal(err)
	}
	if err := <-held; err != nil {
		t.Fatal(err)
	}
}

type senders struct {
	w      *world
	people []*person
	groups [][]byte
}

func newSenders(t *testing.T, parallel int, limit int64) senders {
	t.Helper()
	s := senders{w: newWorldTuned(t, func(c *platform.Config) {
		c.DBMaxConns = parallel
		c.RoomLogTotalLimit = limit
	})}
	for i := range parallel {
		p := s.w.register(fmt.Sprintf("sender-%d", i))
		s.people = append(s.people, p)
		s.groups = append(s.groups, s.w.newGroup(p, fmt.Sprintf("room-%d", i)))
	}
	return s
}

func (s senders) perSecond(each int) float64 {
	s.w.t.Helper()
	var wg sync.WaitGroup
	start := time.Now()
	for i, p := range s.people {
		ctx := s.w.as(p)
		wg.Go(func() {
			for range each {
				s.w.clock.Advance(50 * time.Millisecond)
				_, err := s.w.rooms.SendMessage(ctx, &roomsv1.SendMessageRequest{
					GroupId: s.groups[i], Message: privateMessage(s.groups[i], 0, mls.ContentApplication),
				})
				if err != nil {
					s.w.t.Errorf("send: %v", err)
					return
				}
			}
		})
	}
	wg.Wait()
	return float64(len(s.people)*each) / time.Since(start).Seconds()
}

func TestTheServerCapDoesNotSlowParallelSends(t *testing.T) { //nolint:paralleltest // it measures, so it runs alone
	const parallel, each, rounds = 24, 20, 3
	uncapped, capped := newSenders(t, parallel, 0), newSenders(t, parallel, hugeCap)
	var free, held float64
	for range rounds {
		free = max(free, uncapped.perSecond(each))
		held = max(held, capped.perSecond(each))
	}

	t.Logf("%.0f sends/s without the cap, %.0f with it (%.0f%%)", free, held, 100*held/free)
	// Far looser than the cost measured on a quiet machine: a loaded one moves the two rates apart by itself, and
	// writes that run one at a time keep under half of the rate.
	if held < free/2 {
		t.Fatalf("the cap takes the server from %.0f to %.0f sends/s", free, held)
	}
}

func TestTheStoredLogBytesFollowWelcomesRewritesAndExpiry(t *testing.T) {
	t.Parallel()
	const size = 1000
	var registry *prometheus.Registry
	w := newWorld(t, fx.Populate(&registry))
	expect := func(what string, want int64) {
		t.Helper()
		if got, _ := platformtest.Sample(t, registry, "fresence_room_log_stored_bytes", nil); got != float64(want) {
			t.Fatalf("stored bytes %s: %v, want %d", what, got, want)
		}
	}
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "counted")
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)
	expect("with a pending Welcome", commitBytes+int64(len("welcome")))

	w.ackWelcomes(bob, true)
	expect("after its ack", commitBytes)

	for range 2 {
		if err := w.sendSlot(alice, group, 1, slotOf("status"), size); err != nil {
			t.Fatal(err)
		}
	}
	expect("after a rewrite", commitBytes+size)

	w.expireLogs()
	expect("after expiry", 0)
}
