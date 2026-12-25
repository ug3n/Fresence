package media_test

import (
	"io"
	"net/http"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestRequestsWaitingForOneUploadDoNotFloodTheDatabase(t *testing.T) {
	t.Parallel()
	const waiters, window = 400, 2 * time.Second
	w := newWorld(t, poolOf(24))
	alice, bob := w.register("alice"), w.register("bob")
	mine, theirs := w.newRoom(alice), w.newRoom(bob)
	id := w.upload(bob, photoTo(day, theirs), payload(1024, 1))
	created := w.tusCreate(w.first, alice.token, 16*mib, photoTo(day, mine))
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	path := locationPath(t, created)
	pool, err := pgxpool.New(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	defer pool.Close()
	commits := func() int64 {
		var n int64
		if err := pool.QueryRow(t.Context(), `SELECT xact_commit FROM pg_stat_database WHERE datname = current_database()`).Scan(&n); err != nil {
			t.Fatal(err)
		}
		return n
	}
	measure := func() (perSecond float64, median time.Duration) {
		var took []time.Duration
		start, first := time.Now(), commits()
		for time.Since(start) < window {
			asked := time.Now()
			if _, err := w.getMedia(w.first, bob, id); err != nil {
				t.Errorf("an honest read failed: %v", err)
			}
			took = append(took, time.Since(asked))
			time.Sleep(20 * time.Millisecond)
		}
		slices.Sort(took)
		return float64(commits()-first) / time.Since(start).Seconds(), took[len(took)/2]
	}
	quietRate, quiet := measure()

	body, feed := io.Pipe()
	defer feed.Close()
	w.send(http.MethodPatch, path, alice.token, withHeaders(map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}), body)
	if _, err := feed.Write([]byte{1}); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the PATCH holds the lease", func() bool { held, _ := w.leaseRows(); return held == 1 })
	var waiting sync.WaitGroup
	var refused atomic.Int64
	for range waiters {
		waiting.Go(func() {
			if <-w.send(http.MethodHead, path, alice.token, withHeaders(nil), nil) == http.StatusTooManyRequests {
				refused.Add(1)
			}
		})
	}
	time.Sleep(time.Second)
	rate, loaded := measure()
	_ = feed.Close()
	waiting.Wait()

	t.Logf("quiet: %.0f transactions/s, honest read %s; %d waiting HEADs, %d refused: %.0f transactions/s, honest read %s", quietRate, quiet, waiters, refused.Load(), rate, loaded)
	if rate > quietRate+500 {
		t.Errorf("%d idle requests of one account cost %.0f transactions a second", waiters, rate)
	}
	// The PATCH holds one of the 12 slots of the account.
	if got := refused.Load(); got < waiters-11 {
		t.Errorf("%d of %d requests past the account's slots were refused", got, waiters)
	}
}
