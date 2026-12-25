package media_test

import (
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const chargedAtLeast = 64 << 10

func refusedAs(res reply, code string) bool {
	return res.status == http.StatusTooManyRequests && strings.Contains(string(res.body), code+":")
}

func TestOneByteObjectsAreChargedAsSixtyFourKiB(t *testing.T) {
	t.Parallel()
	w := newWorld(t, func(c *platform.Config) { c.MediaAccountQuota, c.MediaTotalLimit = 2*chargedAtLeast, 33*chargedAtLeast })
	alice, bob := w.register("alice"), w.register("bob")
	a, b := w.newRoom(alice), w.newRoom(bob)
	w.upload(alice, photoTo(day, a), payload(1, 1))
	if res := w.tusCreate(w.first, alice.token, 1, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("a second object of 1 byte under a quota of 128 KiB: %d %s", res.status, res.body)
	}

	if res := w.tusCreate(w.first, alice.token, 1, photoTo(day, a)); !refusedAs(res, "media_quota") {
		t.Errorf("a third object of 1 byte under a quota of 128 KiB: %d %s, want 429 media_quota", res.status, res.body)
	}
	if res := w.tusCreate(w.first, bob.token, 1, photoTo(day, b)); res.status != http.StatusCreated {
		t.Fatalf("a third object of the server under a cap of 33 charged objects: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, bob.token, 1, photoTo(day, b)); !refusedAs(res, "media_server_quota") {
		t.Errorf("a second object of bob, with 3 charged objects of 33 taken: %d %s, want 429 media_server_quota", res.status, res.body)
	}
}

func TestDeletingUploadsAtOnceDoesNotBuyMoreOfThem(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	rooms := make([]room, 50)
	for i := range rooms {
		rooms[i] = w.newRoom(alice)
	}
	album := photoTo(day, rooms...)
	createAndDrop := func(i int) {
		t.Helper()
		created := w.tusCreate(w.first, alice.token, 1, album)
		if created.status != http.StatusCreated {
			t.Fatalf("upload %d of an album to 50 rooms: %d %s", i, created.status, created.body)
		}
		if res := w.do(w.first, http.MethodDelete, locationPath(t, created), alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
			t.Fatalf("delete %d: %d %s", i, res.status, res.body)
		}
	}
	for i := range 100 {
		createAndDrop(i)
	}

	if res := w.tusCreate(w.first, alice.token, 1, album); !refusedAs(res, "media_upload_quota") {
		t.Fatalf("the 101st creation at once: %d %s, want 429 media_upload_quota", res.status, res.body)
	}
	if res := w.tusCreate(w.first, bob.token, 1, photoTo(time.Hour, w.newRoom(bob))); res.status != http.StatusCreated {
		t.Fatalf("a creation of another account: %d %s", res.status, res.body)
	}
	w.clock.Advance(10 * time.Second)
	createAndDrop(100)
	if res := w.tusCreate(w.first, alice.token, 1, album); !refusedAs(res, "media_upload_quota") {
		t.Fatalf("two creations in 10 s after the burst: %d %s, want 429 media_upload_quota", res.status, res.body)
	}
}
