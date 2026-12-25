package media_test

import (
	"bytes"
	"net/http"
	"net/url"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestOnlyMembersOfAnObjectsRoomsGetBytes(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a, b := w.newRoom(alice), w.newRoom(alice)
	w.join(a, alice, bob)
	w.join(b, alice, carol)

	photo := payload(300*1024, 4)
	id := w.upload(alice, photoTo(24*time.Hour, a), photo)

	if got := w.download(bob, id); !bytes.Equal(got, photo) {
		t.Fatal("a member of room A got other bytes than were uploaded")
	}
	if got := w.download(alice, id); !bytes.Equal(got, photo) {
		t.Fatal("the owner got other bytes than were uploaded")
	}
	_, err := w.getMedia(w.first, carol, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	_, err = w.getMedia(w.first, carol, []byte("no such media id"))
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
}

func TestPhotoLifeFromUploadToDeletion(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a, b := w.newRoom(alice), w.newRoom(carol)
	w.join(a, alice, bob)
	w.join(b, carol, bob)
	photo := payload(200*1024, 20)

	id := w.upload(alice, photoTo(time.Hour, a), photo)

	if got := w.download(bob, id); !bytes.Equal(got, photo) {
		t.Fatal("bob of room A got other bytes")
	}
	_, err := w.getMedia(w.first, carol, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	platformtest.Expect(t, w.deleteMedia(bob, id), connect.CodePermissionDenied, "media_not_owner")
	if err := w.deleteMedia(alice, id); err != nil {
		t.Fatal(err)
	}
	_, err = w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("deleted photo left %v", keys)
	}
}

func TestObjectLeavesWithItsOwnerFromTheOnlyRoom(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	id := w.upload(bob, photoTo(24*time.Hour, a), payload(1000, 5))
	if _, err := w.getMedia(w.first, alice, id); err != nil {
		t.Fatal(err)
	}

	w.leave(a, bob)

	platformtest.Eventually(t, "the object of the owner who left is deleted", func() bool { return len(w.objectKeys()) == 0 })
	_, err := w.getMedia(w.first, alice, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	_, err = w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
}

func TestDownloadURLExpiresAndIsBoundToItsObject(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	one := w.upload(alice, photoTo(24*time.Hour, a), payload(500, 8))
	two := w.upload(alice, photoTo(24*time.Hour, a), payload(500, 9))
	res, err := w.getMedia(w.first, alice, one)
	if err != nil {
		t.Fatal(err)
	}
	if !strings.HasPrefix(res.GetUrl(), "https://fresence.test/media/objects/") {
		t.Fatalf("the URL does not point at the server origin: %s", res.GetUrl())
	}
	if want := w.clock.Now().Add(10 * time.Minute); res.GetExpiresAt().AsTime().Sub(want).Abs() > time.Second {
		t.Fatalf("the URL expires at %v, want about %v", res.GetExpiresAt().AsTime(), want)
	}

	u, err := url.Parse(res.GetUrl())
	if err != nil {
		t.Fatal(err)
	}
	other, err := w.getMedia(w.first, alice, two)
	if err != nil {
		t.Fatal(err)
	}
	otherURL, err := url.Parse(other.GetUrl())
	if err != nil {
		t.Fatal(err)
	}
	swapped := *u
	swapped.Path = otherURL.Path
	garbled := *u
	q := u.Query()
	q.Set("sig", "AAAA"+q.Get("sig")[4:])
	garbled.RawQuery = q.Encode()
	stretched := *u
	q = u.Query()
	q.Set("exp", "99999999999")
	stretched.RawQuery = q.Encode()
	unsigned := *u
	unsigned.RawQuery = ""
	twin := *u
	q = u.Query()
	sig := q.Get("sig")
	const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
	unusedBitFlipped := alphabet[strings.IndexByte(alphabet, sig[len(sig)-1])^1]
	q.Set("sig", sig[:len(sig)-1]+string(unusedBitFlipped))
	twin.RawQuery = q.Encode()
	for name, bad := range map[string]*url.URL{
		"another object's id": &swapped, "a damaged signature": &garbled, "a later expiry": &stretched, "no signature": &unsigned,
		"a non-canonical last signature character": &twin,
	} {
		if got := w.fetch(w.first, bad.String(), ""); got.status != http.StatusForbidden {
			t.Errorf("%s: %d, want 403", name, got.status)
		}
	}
	got := w.fetch(w.first, res.GetUrl(), "")
	if got.status != http.StatusOK || got.header.Get("Cache-Control") != "private, no-store" || got.header.Get("X-Content-Type-Options") != "nosniff" {
		t.Fatalf("the intact URL: %d, headers %v", got.status, got.header)
	}
	upper := *u
	upper.Path = strings.ToUpper(u.Path)
	upper.Path = strings.Replace(upper.Path, "/MEDIA/OBJECTS/", "/media/objects/", 1)
	if got := w.fetch(w.first, upper.String(), ""); got.status != http.StatusNotFound {
		t.Fatalf("the id in upper case: %d, want 404", got.status)
	}

	w.clock.Advance(11 * time.Minute)
	if got := w.fetch(w.first, res.GetUrl(), ""); got.status != http.StatusForbidden {
		t.Fatalf("the URL after 11 minutes: %d, want 403", got.status)
	}
}

func TestDownloadServesRanges(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	clip := payload(6*mib, 10)
	id := w.upload(alice, declaration{kind: "clip", rooms: [][]byte{a.id()}, ttl: time.Hour}, clip)
	res, err := w.getMedia(w.first, alice, id)
	if err != nil {
		t.Fatal(err)
	}

	part := w.fetch(w.first, res.GetUrl(), "bytes=1000-1999")
	if part.status != http.StatusPartialContent || !bytes.Equal(part.body, clip[1000:2000]) {
		t.Fatalf("range: %d with %d bytes", part.status, len(part.body))
	}
	if got, want := part.header.Get("Content-Range"), "bytes 1000-1999/6291456"; got != want {
		t.Fatalf("Content-Range %q, want %q", got, want)
	}
	tail := w.fetch(w.first, res.GetUrl(), "bytes=-500")
	if tail.status != http.StatusPartialContent || !bytes.Equal(tail.body, clip[len(clip)-500:]) {
		t.Fatalf("suffix range: %d with %d bytes", tail.status, len(tail.body))
	}
	if got := w.fetch(w.first, res.GetUrl(), "bytes=99999999-"); got.status != http.StatusRequestedRangeNotSatisfiable {
		t.Fatalf("a range past the end: %d, want 416", got.status)
	}
	whole := w.fetch(w.first, res.GetUrl(), "")
	if whole.header.Get("Accept-Ranges") != "bytes" || whole.status != http.StatusOK || !bytes.Equal(whole.body, clip) {
		t.Fatalf("whole object: %d, Accept-Ranges %q", whole.status, whole.header.Get("Accept-Ranges"))
	}
}
