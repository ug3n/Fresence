package media_test

import (
	"bytes"
	"net/http"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestUploadsWithoutAByteHoldTheServerCapForDays(t *testing.T) {
	t.Parallel()
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 256 * mib })
	mallory, alice := w.register("mallory"), w.register("alice")
	m, a := w.newRoom(mallory), w.newRoom(alice)
	created := w.tusCreate(w.first, mallory.token, 16*mib, photoTo(day, m))
	if created.status != http.StatusCreated {
		t.Fatalf("reserve: %d %s", created.status, created.body)
	}
	path := locationPath(t, created)
	for range 3 * 24 * 60 / 59 {
		w.clock.Advance(59 * time.Minute)
		mallory.token = w.signIn(mallory.actor)
		w.tusHead(w.first, mallory.token, path)
		w.sweep()
	}
	alice.token = w.signIn(alice.actor)
	if res := w.tusCreate(w.first, alice.token, 16*mib, photoTo(day, a)); res.status != http.StatusCreated {
		t.Fatalf("three days on, with 0 bytes sent by the holder, an upload of 16 MiB gets %d %s", res.status, res.body)
	}
}

func TestOnlyBytesKeepAnUploadFromBeingIdle(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	quiet := locationPath(t, w.tusCreate(w.first, alice.token, mib, photoTo(day, a)))
	fed := locationPath(t, w.tusCreate(w.first, alice.token, mib, photoTo(day, a)))

	w.clock.Advance(59 * time.Minute)
	alice.token = w.signIn(alice.actor)
	w.tusHead(w.first, alice.token, quiet)
	if res := w.tusPatch(w.first, alice.token, quiet, 7, bytes.NewReader([]byte{1})); res.status != http.StatusConflict {
		t.Fatalf("patch at a wrong offset: %d %s", res.status, res.body)
	}
	if res := w.tusPatch(w.first, alice.token, fed, 0, bytes.NewReader([]byte{1})); res.status != http.StatusNoContent {
		t.Fatalf("patch of one byte: %d %s", res.status, res.body)
	}
	w.clock.Advance(2 * time.Minute)
	w.sweep()

	if res := w.tusHead(w.first, alice.token, quiet); res.status != http.StatusNotFound {
		t.Fatalf("an upload that only had a HEAD and a refused PATCH: %d", res.status)
	}
	if res := w.tusHead(w.first, alice.token, fed); res.status != http.StatusOK {
		t.Fatalf("an upload that got a byte: %d", res.status)
	}
}

func TestAnUploadFedByteByByteEndsAtItsMaximumAge(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	path := locationPath(t, w.tusCreate(w.first, alice.token, mib, photoTo(day, a)))
	sent := 0
	for range 8 {
		w.clock.Advance(59 * time.Minute)
		w.sweep()
		alice.token = w.signIn(alice.actor)
		if res := w.tusPatch(w.first, alice.token, path, int64(sent), bytes.NewReader([]byte{1})); res.status != http.StatusNoContent {
			break
		}
		sent++
	}
	if sent != 6 {
		t.Fatalf("an upload fed one byte every 59 minutes took %d bytes", sent)
	}
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("the bucket still holds %v", keys)
	}
}
