package media_test

import (
	"bytes"
	"net/http"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestPatchesOfOneByteRewriteThePartOnlyUpToTheRateAndFillTheCap(t *testing.T) {
	t.Parallel()
	const parked, burst, declared = mib, 200, 6 * mib
	w, tap := worldBehindBucketTap(t, func(c *platform.Config) { c.MediaTotalLimit = 6 << 30 })
	alice := w.register("alice")
	a := w.newRoom(alice)
	finished := w.tusCreate(w.first, alice.token, 1, photoTo(day, a))
	if res := w.tusPatch(w.first, alice.token, locationPath(t, finished), 0, bytes.NewReader([]byte{1})); res.status != http.StatusNoContent {
		t.Fatalf("patch of the finished upload: %d %s", res.status, res.body)
	}
	path := locationPath(t, w.tusCreate(w.first, alice.token, declared, photoTo(day, a)))
	if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(payload(parked, 1))); res.status != http.StatusNoContent {
		t.Fatalf("first patch: %d %s", res.status, res.body)
	}

	sent, offset := 2, int64(parked)
	var refused reply
	for ; sent <= burst; sent++ {
		refused = w.tusPatch(w.first, alice.token, path, offset, bytes.NewReader([]byte{1}))
		if refused.status != http.StatusNoContent {
			break
		}
		offset++
	}
	if sent != burst || refused.status != http.StatusTooManyRequests {
		t.Fatalf("after %d patches at once: %d %s, want %d answered and then 429", sent, refused.status, refused.body, burst)
	}

	tap.reset()
	for name, res := range map[string]reply{
		"PATCH": w.tusPatch(w.first, alice.token, path, offset, bytes.NewReader([]byte{1})),
		"HEAD":  w.tusHead(w.first, alice.token, path),
		"overridden HEAD": w.do(w.first, http.MethodPost, path, alice.token,
			withHeaders(map[string]string{"X-HTTP-Method-Override": http.MethodHead}), nil),
		"DELETE of a foreign multipart id": w.do(w.first, http.MethodDelete, path+"x", alice.token, withHeaders(nil), nil),
	} {
		if res.status != http.StatusTooManyRequests || res.header.Get("Retry-After") != "5" {
			t.Errorf("%s over the rate: %d %s, Retry-After %q", name, res.status, res.body, res.header.Get("Retry-After"))
		}
	}
	if calls := tap.all(); len(calls) != 0 {
		t.Errorf("refused requests asked the bucket: %v", calls)
	}
	if res := w.tusHead(w.first, alice.token, locationPath(t, finished)); res.status != http.StatusOK {
		t.Errorf("HEAD of a finished upload over the rate: %d %s", res.status, res.body)
	}

	// Every patch wrote the part anew, so all but the last one of at least parked bytes count as removed.
	stored, _ := platformtest.Sample(t, w.registry, "fresence_media_stored_bytes", nil)
	if want := float64(declared + (burst-2)*parked); stored < want {
		t.Errorf("the cap counts %.1f MiB, want at least %.1f", stored/mib, want/mib)
	}

	w.clock.Advance(5 * time.Second)
	if res := w.tusHead(w.first, alice.token, path); res.status != http.StatusOK || res.offset != offset {
		t.Fatalf("HEAD after the wait: %d %s, offset %d, want %d", res.status, res.body, res.offset, offset)
	}
}
