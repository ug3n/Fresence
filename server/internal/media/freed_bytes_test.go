package media_test

import (
	"bytes"
	"context"
	"net/http"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const pastTheFreedWindow = 17 * time.Minute

func (w *world) mustDelete(p *person, id []byte) {
	w.t.Helper()
	if err := w.deleteMedia(p, id); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) exec(query string) (rows int64) {
	w.t.Helper()
	pool, err := pgxpool.New(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	defer pool.Close()
	tag, err := pool.Exec(context.WithoutCancel(w.t.Context()), query)
	if err != nil {
		w.t.Fatal(err)
	}
	return tag.RowsAffected()
}

func (w *world) reservationsReleased() {
	w.t.Helper()
	platformtest.Eventually(w.t, "the reservations are released", func() bool {
		w.sweep()
		return w.exec(`SELECT 1 FROM media.uploads WHERE finished_at IS NULL OR finished_at = to_timestamp(0)`) == 0
	})
}

func TestUploadingAndDeletingInALoopStopsAtTheServerCap(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 256 * unit })
	alice, bob := w.register("alice"), w.register("bob")
	a, b := w.newRoom(alice), w.newRoom(bob)
	data := payload(2*unit, 1)

	looped := 0
	for looped < 20 {
		created := w.tusCreate(w.first, alice.token, 2*unit, photoTo(day, a))
		if refusedByServerCap(created) {
			break
		}
		done := w.tusPatch(w.first, alice.token, locationPath(t, created), 0, bytes.NewReader(data))
		if done.status != http.StatusNoContent {
			t.Fatalf("upload %d: %d %s", looped, done.status, done.body)
		}
		w.mustDelete(alice, done.mediaID)
		looped++
	}
	if looped != 7 {
		t.Fatalf("%d uploads of 2 units deleted at once before the cap of 256 refused, want 7", looped)
	}
	if got, _ := platformtest.Sample(t, w.registry, "fresence_media_stored_bytes", nil); got != 14*unit {
		t.Fatalf("stored bytes after the loop: %v, want the %d removed", got, 14*unit)
	}
	w.upload(bob, photoTo(day, b), data)

	w.clock.Advance(pastTheFreedWindow)
	w.upload(alice, photoTo(day, a), data)
}

func TestBytesOfEveryRemovalCountAgainstTheServerCapForAWhile(t *testing.T) {
	t.Parallel()
	const declared, sent = 7 * mib, 6 * mib
	partial := func(w *world, p *person, r room, token string) string {
		d := photoTo(day, r)
		d.token = token
		created := w.tusCreate(w.first, p.token, declared, d)
		path := locationPath(w.t, created)
		if res := w.tusPatch(w.first, p.token, path, 0, bytes.NewReader(payload(sent, 1))); res.status != http.StatusNoContent || res.offset != sent {
			w.t.Fatalf("a partial patch: %d %s, offset %d", res.status, res.body, res.offset)
		}
		return path
	}
	discard := func(w *world, p *person, path string) {
		if res := w.do(w.first, http.MethodDelete, path, p.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
			w.t.Fatalf("delete %s: %d %s", path, res.status, res.body)
		}
	}
	for name, remove := range map[string]func(*world, *person, room){
		"deleted": func(w *world, p *person, r room) {
			w.mustDelete(p, w.upload(p, photoTo(day, r), payload(sent, 1)))
		},
		"expired": func(w *world, p *person, r room) {
			w.upload(p, photoTo(time.Minute, r), payload(sent, 1))
			w.clock.Advance(2 * time.Minute)
			platformtest.Eventually(w.t, "the object expired", func() bool {
				w.sweep()
				return w.exec(`SELECT 1 FROM media.objects`) == 0
			})
		},
		"terminated": func(w *world, p *person, r room) {
			discard(w, p, partial(w, p, r, ""))
		},
		"discarded by token": func(w *world, p *person, r room) {
			partial(w, p, r, "ab12")
			discard(w, p, "/media/uploads/~ab12")
		},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 200 * mib })
			alice := w.register("alice")
			a := w.newRoom(alice)
			remove(w, alice, a)
			w.reservationsReleased()

			if res := w.tusCreate(w.first, alice.token, declared, photoTo(day, a)); !refusedByServerCap(res) {
				t.Fatalf("right after the removal: %d %s, want 429 media_server_quota", res.status, res.body)
			}
			w.clock.Advance(pastTheFreedWindow)
			if res := w.tusCreate(w.first, alice.token, declared, photoTo(day, a)); res.status != http.StatusCreated {
				t.Fatalf("after the storage let go of the bytes: %d %s", res.status, res.body)
			}
		})
	}
}

func TestAClosedReservationCountsAgainstTheServerCapUntilReleased(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaTotalLimit = 48 * unit })
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.exec(`INSERT INTO media.upload_locks (upload_id, holder, expires_at) VALUES (encode('sweep', 'hex'), 'test', now() + interval '1 hour')`)
	d := photoTo(day, a)
	d.token = "ab12"
	if res := w.tusCreate(w.first, alice.token, 2*unit, d); res.status != http.StatusCreated {
		t.Fatalf("reserve: %d %s", res.status, res.body)
	}
	if res := w.do(w.first, http.MethodDelete, "/media/uploads/~ab12", alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
		t.Fatalf("discard: %d %s", res.status, res.body)
	}

	if res := w.tusCreate(w.first, alice.token, 2*unit, photoTo(day, a)); !refusedByServerCap(res) {
		t.Fatalf("with a closed reservation no sweep released: %d %s, want 429 media_server_quota", res.status, res.body)
	}
}

func TestAPhotoIsReplacedAtAFullQuotaUnderTheServerCap(t *testing.T) {
	t.Parallel()
	const unit = chargedAtLeast
	w := newWorld(t, func(c *platform.Config) { c.MediaAccountQuota, c.MediaTotalLimit = 4*unit, 1024*unit })
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.mustDelete(alice, w.upload(alice, photoTo(day, a), payload(4*unit, 1)))
	w.upload(alice, photoTo(day, a), payload(4*unit, 2))
}
