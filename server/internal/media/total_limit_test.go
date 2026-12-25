package media_test

import (
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func refusedByServerCap(res reply) bool {
	return res.status == http.StatusTooManyRequests && strings.Contains(string(res.body), "media_server_quota")
}

func TestTheServerCapRefusesNewUploadsOfEveryAccount(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 52 * unit })
	alice, bob := w.register("alice"), w.register("bob")
	a, b := w.newRoom(alice), w.newRoom(bob)
	stored := w.upload(alice, photoTo(day, a), payload(2*unit, 1))
	if res := w.tusCreate(w.first, bob.token, 2*unit, photoTo(day, b)); res.status != http.StatusCreated {
		t.Fatalf("a reservation under the cap: %d %s", res.status, res.body)
	}

	for _, p := range []struct {
		who  *person
		room room
	}{{alice, a}, {bob, b}} {
		if res := w.tusCreate(w.first, p.who.token, unit+1, photoTo(time.Hour, p.room)); !refusedByServerCap(res) {
			t.Fatalf("over the share of the cap: %d %s, want 429 media_server_quota", res.status, res.body)
		}
	}
	if res := w.tusCreate(w.first, alice.token, unit, photoTo(time.Hour, a)); res.status != http.StatusCreated {
		t.Fatalf("up to the share of the cap: %d %s", res.status, res.body)
	}
	if got := w.download(alice, stored); len(got) != 2*unit {
		t.Fatalf("a download at the share of the cap returned %d bytes", len(got))
	}

	w.clock.Advance(61 * time.Minute)
	w.sweep()
	if res := w.tusCreate(w.first, bob.token, 3*unit, photoTo(time.Hour, b)); res.status != http.StatusCreated {
		t.Fatalf("after the sweep released the reservations: %d %s", res.status, res.body)
	}
}

func TestAccountsAtTheirQuotaDoNotFillTheServerCap(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaAccountQuota, c.MediaTotalLimit = 16*unit, 64*unit })
	for _, name := range []string{"alice", "bob", "carol", "dave"} {
		p := w.register(name)
		r := w.newRoom(p)
		for range 4 {
			res := w.tusCreate(w.first, p.token, 4*unit, photoTo(day, r))
			if res.status != http.StatusCreated && !refusedByServerCap(res) {
				t.Fatalf("%s reserving up to its quota: %d %s", name, res.status, res.body)
			}
		}
	}

	erin := w.register("erin")
	if res := w.tusCreate(w.first, erin.token, unit, photoTo(day, w.newRoom(erin))); res.status != http.StatusCreated {
		t.Fatalf("a newcomer after four accounts took all they could: %d %s", res.status, res.body)
	}
}

func TestTheStoredBytesGaugeCountsWhatTheServerCapCounts(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		name  string
		limit int64
	}{{"capped", 33 * chargedAtLeast}, {"uncapped", 0}} {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = tc.limit })
			alice := w.register("alice")
			a := w.newRoom(alice)
			gauge := func(name string) (float64, bool) { return platformtest.Sample(t, w.registry, name, nil) }

			if got, ok := gauge("fresence_media_stored_bytes"); !ok || got != 0 {
				t.Fatalf("stored bytes of an empty server: %v %t, want 0", got, ok)
			}
			w.upload(alice, photoTo(day, a), payload(100, 1))
			if got, ok := gauge("fresence_media_stored_bytes"); !ok || got != chargedAtLeast {
				t.Fatalf("stored bytes after an upload of 100: %v %t, want %d", got, ok, chargedAtLeast)
			}
			if res := w.tusCreate(w.first, alice.token, chargedAtLeast, photoTo(day, a)); res.status != http.StatusCreated {
				t.Fatalf("reserve: %d %s", res.status, res.body)
			}
			if got, ok := gauge("fresence_media_stored_bytes"); !ok || got != 2*chargedAtLeast {
				t.Fatalf("stored bytes with a reservation: %v %t, want %d", got, ok, 2*chargedAtLeast)
			}
			if got, ok := gauge("fresence_media_total_limit_bytes"); ok != (tc.limit > 0) || got != float64(tc.limit) {
				t.Fatalf("the cap gauge: %v %t, want it only with a cap, at %d", got, ok, tc.limit)
			}
		})
	}
}

func TestConcurrentCreatesOfDifferentAccountsRaceTheServerCap(t *testing.T) {
	t.Parallel()
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 18 * chargedAtLeast })
	var people [6]*person
	var rooms [6]room
	for i, name := range []string{"alice", "bob", "carol", "dave", "erin", "frank"} {
		people[i] = w.register(name)
		rooms[i] = w.newRoom(people[i])
	}

	var results [6]reply
	var wg sync.WaitGroup
	for i := range results {
		wg.Go(func() { results[i] = w.tusCreate(w.first, people[i].token, 100, photoTo(time.Hour, rooms[i])) })
	}
	wg.Wait()

	created := 0
	for _, res := range results {
		switch {
		case res.status == http.StatusCreated:
			created++
		case !refusedByServerCap(res):
			t.Fatalf("a racing create: %d %s", res.status, res.body)
		}
	}
	if created != 3 {
		t.Fatalf("%d of 6 racing reservations succeeded under a cap with room for 3, want exactly 3", created)
	}
}

func TestUploadsTheServerCapRefusesRunOutOfTheRate(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 16 * unit })
	alice := w.register("alice")
	room := w.newRoom(alice)

	refused := 0
	for refused <= 200 {
		res := w.tusCreate(w.first, alice.token, 4*unit, photoTo(day, room))
		if refusedAs(res, "media_upload_quota") {
			break
		}
		if !refusedByServerCap(res) {
			t.Fatalf("an upload over the share: %d %s, want 429 media_server_quota", res.status, res.body)
		}
		refused++
	}
	if refused > 200 {
		t.Fatalf("%d refused uploads in a row each summed the whole table under the lock of all accounts, want about 100 and then the rate", refused)
	}
}
