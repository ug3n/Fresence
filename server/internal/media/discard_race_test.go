package media_test

import (
	"io"
	"net/http"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestADiscardInterruptsARunningPatch(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{UploadLease: time.Second})
	alice := w.register("alice")
	a := w.newRoom(alice)
	d := photoTo(day, a)
	d.token = "aa00"
	created := w.tusCreate(w.first, alice.token, 16*mib, d)
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	body, feed := io.Pipe()
	defer feed.Close()
	answer := w.send(http.MethodPatch, locationPath(t, created), alice.token, withHeaders(map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}), body)
	if _, err := feed.Write(payload(mib, 1)); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the PATCH holds the lease", func() bool { held, _ := w.leaseRows(); return held == 1 })

	if res := w.do(w.first, http.MethodDelete, "/media/uploads/~"+d.token, alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
		t.Fatalf("discard: %d %s", res.status, res.body)
	}

	select {
	case status := <-answer:
		if status < http.StatusBadRequest {
			t.Errorf("the interrupted PATCH answered %d", status)
		}
	case <-time.After(10 * time.Second):
		t.Fatal("the PATCH of a discarded upload is still running")
	}
	platformtest.Eventually(t, "the bytes of the discarded upload leave the bucket", func() bool {
		w.sweep()
		return len(platformtest.Keys(t, w.bucket, "uploads/")) == 0 && len(w.objectKeys()) == 0
	})
}

func TestAPatchThatSendsNothingIsEndedAndFreesItsLease(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{ReadStall: time.Second})
	alice := w.register("alice")
	a := w.newRoom(alice)
	created := w.tusCreate(w.first, alice.token, 16*mib, photoTo(day, a))
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	body, feed := io.Pipe()
	defer feed.Close()
	answer := w.send(http.MethodPatch, locationPath(t, created), alice.token, withHeaders(map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}), body)
	platformtest.Eventually(t, "the PATCH holds the lease", func() bool { held, _ := w.leaseRows(); return held == 1 })

	select {
	case <-answer:
	case <-time.After(10 * time.Second):
		t.Fatal("a PATCH that sends nothing is still running")
	}
	platformtest.Eventually(t, "the lease is free", func() bool { held, _ := w.leaseRows(); return held == 0 })
}

func TestBytesOfAPatchOutliveTheUploadDiscardedByItsToken(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	const rounds, sent = 3, 5*mib - 1
	for i := range rounds {
		d := photoTo(day, a)
		d.token = "aa0" + string(rune('0'+i))
		created := w.tusCreate(w.first, alice.token, 16*mib, d)
		if created.status != http.StatusCreated {
			t.Fatalf("create: %d %s", created.status, created.body)
		}
		body, feed := io.Pipe()
		patched := make(chan int, 1)
		go func() { patched <- w.tusPatch(w.first, alice.token, locationPath(t, created), 0, body).status }()
		if _, err := feed.Write(payload(sent, uint64(i))); err != nil {
			t.Fatal(err)
		}
		platformtest.Eventually(t, "the PATCH holds the lease", func() bool { held, _ := w.leaseRows(); return held > 0 })
		if res := w.do(w.first, http.MethodDelete, "/media/uploads/~"+d.token, alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
			t.Fatalf("discard: %d %s", res.status, res.body)
		}
		_ = feed.Close()
		t.Logf("patch answered %d", <-patched)
	}
	w.clock.Advance(3 * time.Hour)
	platformtest.Eventually(t, "the bytes of the discarded uploads leave the bucket", func() bool {
		w.sweep()
		return len(platformtest.Keys(t, w.bucket, "uploads/")) == 0 && len(w.objectKeys()) == 0
	})
}
