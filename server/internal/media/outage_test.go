package media_test

import (
	"net/http"
	"net/url"
	"sync"
	"testing"
	"time"

	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func worldBehindBucketProxy(t *testing.T) (*world, *platformtest.Proxy) {
	t.Helper()
	var proxy *platformtest.Proxy
	w := newWorld(t, func(c *platform.Config) {
		if proxy == nil {
			u, err := url.Parse(c.S3.Endpoint)
			if err != nil {
				t.Fatal(err)
			}
			proxy = platformtest.NewProxy(t, u.Host)
		}
		c.S3.Endpoint = "http://" + proxy.Addr()
	})
	t.Cleanup(proxy.Up)
	return w, proxy
}

func (w *world) wantNoMediaTransactionWaiting() {
	w.t.Helper()
	pool, err := pgxpool.New(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	defer pool.Close()
	time.Sleep(3 * time.Second)
	var waiting int
	err = pool.QueryRow(w.t.Context(), `SELECT count(*) FROM pg_stat_activity
		WHERE datname = current_database() AND state = 'idle in transaction'
		AND state_change < now() - interval '1 second' AND query LIKE '%media%'`).Scan(&waiting)
	if err != nil {
		w.t.Fatal(err)
	}
	if waiting != 0 {
		w.t.Fatalf("%d transactions of media wait for the bucket", waiting)
	}
}

func TestAHungBucketHoldsNoTransactionWhenAnAccountCloses(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketProxy(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.upload(alice, photoTo(day, a), payload(1000, 31))
	if res := w.tusCreate(w.first, alice.token, 5*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("pending upload: %d", res.status)
	}

	bucket.Hang()
	w.closeAccount(alice)
	w.wantNoMediaTransactionWaiting()

	bucket.Up()
	platformtest.Eventually(t, "the closed account's object is removed", func() bool { return len(w.objectKeys()) == 0 })
}

func TestACleanupTheBucketRefusedIsFinishedByALaterSweep(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketProxy(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.upload(alice, photoTo(day, a), payload(1000, 34))
	if res := w.tusCreate(w.first, alice.token, 5*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("pending upload: %d", res.status)
	}

	bucket.Down()
	w.closeAccount(alice)
	platformtest.Eventually(t, "a sweep fails to remove the closed account's object", func() bool {
		return len(w.first.app.Logs.Lines("media_remove_failed")) > 0
	})

	bucket.Up()
	platformtest.Eventually(t, "a later sweep removes the object and aborts the upload", func() bool {
		w.sweep()
		parts, err := w.bucket.Client.ListMultipartUploads(t.Context(), &s3.ListMultipartUploadsInput{Bucket: &w.bucket.Bucket})
		return err == nil && len(parts.Uploads) == 0 && len(w.objectKeys()) == 0
	})
}

func TestAHungBucketHoldsNoTransactionWhenAnOwnerLeaves(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketProxy(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(bob)
	w.join(a, bob, alice)
	id := w.upload(alice, photoTo(day, a), payload(1000, 32))

	bucket.Hang()
	w.leave(a, alice)
	w.wantNoMediaTransactionWaiting()
	if _, err := w.getMedia(w.first, alice, id); err == nil {
		t.Fatal("the object of a left room is still served while the bucket hangs")
	}

	bucket.Up()
	platformtest.Eventually(t, "the object is removed", func() bool { return len(w.objectKeys()) == 0 })
}

func TestAHungBucketHoldsNoTransactionDuringASweep(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketProxy(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.upload(alice, photoTo(time.Hour, a), payload(1000, 33))
	w.clock.Advance(2 * time.Hour)

	bucket.Hang()
	var sweep sync.WaitGroup
	sweep.Go(w.sweep)
	w.wantNoMediaTransactionWaiting()

	bucket.Up()
	sweep.Wait()
	platformtest.Eventually(t, "the expired object is removed", func() bool { return len(w.objectKeys()) == 0 })
}
