package media_test

import (
	"net/http"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/aws/aws-sdk-go-v2/service/s3"

	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const day = 24 * time.Hour

func TestExpiredPhotoIsGoneFromTheBucket(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	id := w.upload(alice, photoTo(time.Hour, a), payload(1000, 11))
	if len(w.objectKeys()) != 1 {
		t.Fatal("the uploaded object is not in the bucket")
	}

	w.clock.Advance(59 * time.Minute)
	w.sweep()
	if len(w.objectKeys()) != 1 {
		t.Fatal("the sweep removed an object before its lifetime passed")
	}

	w.clock.Advance(2 * time.Minute)
	_, err := w.getMedia(w.first, alice, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	w.sweep()
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("an expired object left %v in the bucket", keys)
	}
	_, err = w.getMedia(w.first, alice, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
}

func TestOwnerSetsLifetimeUpToSevenDaysFromCreation(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	created := w.clock.Now()
	id := w.upload(alice, photoTo(day, a), payload(1000, 12))

	res, err := w.setTTL(alice, id, 7*day-time.Second)
	if err != nil {
		t.Fatal(err)
	}
	if want := created.Add(7 * day); res.GetExpiresAt().AsTime().Sub(want).Abs() > 2*time.Second {
		t.Fatalf("expires %v, want the full 7 days after creation: %v", res.GetExpiresAt().AsTime(), want)
	}

	w.clock.Advance(12 * time.Hour)
	res, err = w.setTTL(alice, id, 6*day)
	if err != nil {
		t.Fatal(err)
	}
	if want := w.clock.Now().Add(6 * day); res.GetExpiresAt().AsTime().Sub(want).Abs() > 2*time.Second {
		t.Fatalf("expires %v, want 6 days after the call: %v", res.GetExpiresAt().AsTime(), want)
	}

	w.clock.Advance(5 * day)
	alice.token = w.signIn(alice.actor)
	w.sweep()
	if _, err := w.getMedia(w.first, alice, id); err != nil {
		t.Fatalf("after the original lifetime: %v", err)
	}
	_, err = w.setTTL(alice, id, 2*day)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "media_ttl_too_long")
	_, err = w.setTTL(alice, id, 36*time.Hour+time.Second)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "media_ttl_too_long")
	_, err = w.setTTL(alice, id, 7*day+time.Second)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "media_ttl_invalid")
	_, err = w.setTTL(alice, id, 0)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "media_ttl_invalid")

	res, err = w.setTTL(alice, id, 36*time.Hour-time.Second)
	if err != nil {
		t.Fatalf("up to 7 days after creation: %v", err)
	}
	if want := created.Add(7 * day); res.GetExpiresAt().AsTime().Sub(want).Abs() > 2*time.Second {
		t.Fatalf("expires %v, want %v", res.GetExpiresAt().AsTime(), want)
	}
	if _, err := w.setTTL(alice, id, time.Minute); err != nil {
		t.Fatalf("shorten: %v", err)
	}
	w.clock.Advance(2 * time.Minute)
	w.sweep()
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("a shortened object left %v", keys)
	}
}

func TestTwoReplicasSweepingAtOnceDeleteEachObjectOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	var other media.Janitor
	w.start(&other)
	alice := w.register("alice")
	a := w.newRoom(alice)
	const objects = 6
	ids := make(map[string]bool)
	for i := range objects {
		ids[string(w.upload(alice, photoTo(time.Hour, a), payload(1000, uint64(60+i))))] = true
	}
	w.clock.Advance(2 * time.Hour)

	var wg sync.WaitGroup
	for _, j := range []media.Janitor{w.janitor, other} {
		wg.Go(func() {
			if err := j.Sweep(t.Context()); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()

	platformtest.Eventually(t, "every expired object is announced as deleted", func() bool { return w.deletions.distinct() == objects })
	time.Sleep(500 * time.Millisecond)
	for id, n := range w.deletions.counts() {
		if !ids[id] || n != 1 {
			t.Fatalf("object %x announced deleted %d times, known: %v", id, n, ids[id])
		}
	}
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("expired objects left %v", keys)
	}
}

func TestOnlyTheOwnerChangesAnObject(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	id := w.upload(alice, photoTo(day, a), payload(1000, 13))

	platformtest.Expect(t, w.deleteMedia(bob, id), connect.CodePermissionDenied, "media_not_owner")
	_, err := w.setTTL(bob, id, time.Minute)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "media_not_owner")
	platformtest.Expect(t, w.deleteMedia(carol, id), connect.CodeNotFound, "media_not_found")
	_, err = w.setTTL(carol, id, time.Minute)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	if len(w.objectKeys()) != 1 {
		t.Fatal("a member's refused delete removed the object")
	}

	if err := w.deleteMedia(alice, id); err != nil {
		t.Fatal(err)
	}
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("a deleted object left %v", keys)
	}
	_, err = w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	platformtest.Expect(t, w.deleteMedia(alice, id), connect.CodeNotFound, "media_not_found")
}

func TestQuotaCountsStoredObjects(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	var ids [][]byte
	for i := range 7 {
		ids = append(ids, w.upload(alice, photoTo(day, a), payload(12*mib, uint64(100+i))))
	}
	ids = append(ids, w.upload(alice, photoTo(day, a), payload(11*mib, 200)))

	res := w.tusCreate(w.first, alice.token, 8*mib, photoTo(day, a))
	if res.status != http.StatusTooManyRequests || string(res.body) != "media_quota: the account quota of 100 MiB is used\n" {
		t.Fatalf("95 MiB held and 8 MiB declared: %d %q", res.status, res.body)
	}
	if res := w.tusCreate(w.first, bob.token, 8*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("another account's quota is its own: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, alice.token, 5*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("exactly 100 MiB: %d %s", res.status, res.body)
	}

	if err := w.deleteMedia(alice, ids[0]); err != nil {
		t.Fatal(err)
	}
	if res := w.tusCreate(w.first, alice.token, 8*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("after deleting 12 MiB: %d %s", res.status, res.body)
	}
}

func TestClosedAccountLosesItsMedia(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(bob)
	w.join(a, bob, alice)
	w.upload(alice, photoTo(day, a), payload(1000, 14))
	w.upload(alice, photoTo(day, a), payload(2000, 15))
	kept := w.upload(bob, photoTo(day, a), payload(3000, 16))
	pending := w.tusCreate(w.first, alice.token, 5*mib, photoTo(day, a))
	if pending.status != http.StatusCreated {
		t.Fatalf("pending upload: %d", pending.status)
	}
	if len(w.objectKeys()) != 3 {
		t.Fatalf("setup: %v", w.objectKeys())
	}

	w.closeAccount(alice)

	platformtest.Eventually(t, "only bob's object remains and the unfinished upload is aborted", func() bool {
		parts, err := w.bucket.Client.ListMultipartUploads(t.Context(), &s3.ListMultipartUploadsInput{Bucket: &w.bucket.Bucket})
		return err == nil && len(parts.Uploads) == 0 && len(w.objectKeys()) == 1
	})
	if _, err := w.getMedia(w.first, bob, kept); err != nil {
		t.Fatalf("the other account's object: %v", err)
	}
	if res := w.tusCreate(w.first, bob.token, 5*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("bob's quota: %d", res.status)
	}
}

func TestErasedAccountLosesItsMedia(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(bob)
	w.join(a, bob, alice)
	w.upload(alice, photoTo(day, a), payload(1000, 17))

	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}

	platformtest.Eventually(t, "the erased account's object is removed from the bucket", func() bool { return len(w.objectKeys()) == 0 })
}

func TestCensusCountsTheBytesOfStoredObjects(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	first := w.upload(alice, photoTo(time.Hour, a), payload(1000, 21))
	w.upload(alice, photoTo(time.Hour, a), payload(234, 22))

	total, err := w.census.TotalStoredBytes(t.Context())
	if err != nil || total != 1234 {
		t.Fatalf("two objects of 1000 and 234 bytes: got %d (%v)", total, err)
	}

	if err := w.deleteMedia(alice, first); err != nil {
		t.Fatal(err)
	}
	total, err = w.census.TotalStoredBytes(t.Context())
	if err != nil || total != 234 {
		t.Fatalf("after deleting the first: got %d (%v)", total, err)
	}
}
