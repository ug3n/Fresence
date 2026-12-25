package media_test

import (
	"net/http"
	"strings"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func enforceTiers(c *platform.Config) { c.EnforceTiers = true }

func (w *world) refusedUploads() float64 {
	w.t.Helper()
	n, _ := platformtest.Sample(w.t, w.registry, "fresence_tier_refused_total", map[string]string{"limit": platform.LimitMediaUpload})
	return n
}

func TestUnlinkedAccountCannotCreateAnUploadUntilItJoinsARoom(t *testing.T) {
	t.Parallel()
	w := newWorld(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	d := photoTo(time.Hour, a)

	res := w.tusCreate(w.first, alice.token, 100, d)
	if res.status != http.StatusForbidden || !strings.Contains(string(res.body), "account_unlinked") || !strings.Contains(string(res.body), platform.LimitMediaUpload) {
		t.Fatalf("unlinked create: %d %s, want 403 account_unlinked naming media_upload", res.status, res.body)
	}
	if keys := platformtest.Keys(t, w.bucket, ""); len(keys) != 0 {
		t.Fatalf("a refused upload left %v in the bucket", keys)
	}
	if got := w.refusedUploads(); got != 1 {
		t.Fatalf("fresence_tier_refused_total{limit=media_upload} = %v, want 1", got)
	}

	w.join(a, alice, bob)
	platformtest.Eventually(t, "the same upload passes once the account is linked", func() bool {
		w.clock.Advance(31 * time.Second)
		return w.tusCreate(w.first, alice.token, 100, d).status == http.StatusCreated
	})
}

func TestLinkedAccountKeepsItsMediaQuotaWhenTiersAreEnforced(t *testing.T) {
	t.Parallel()
	w := newWorld(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	d := photoTo(time.Hour, a)
	platformtest.Eventually(t, "alice is linked", func() bool {
		w.clock.Advance(31 * time.Second)
		return w.tusCreate(w.first, alice.token, 100, d).status == http.StatusCreated
	})

	w.fillStored(alice, a)
	for range 2 {
		if res := w.tusCreate(w.first, alice.token, 16*mib, d); res.status != http.StatusCreated {
			t.Fatalf("under 100 MiB: %d %s, want 201", res.status, res.body)
		}
	}
	res := w.tusCreate(w.first, alice.token, 16*mib, d)
	if res.status != http.StatusTooManyRequests || !strings.Contains(string(res.body), "media_quota") {
		t.Fatalf("over 100 MiB: %d %s, want 429 media_quota, not an unlinked refusal", res.status, res.body)
	}
}

func TestUnlinkedAccountUploadsAsBeforeWhenTiersAreNotEnforced(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)

	if res := w.tusCreate(w.first, alice.token, 100, photoTo(time.Hour, a)); res.status != http.StatusCreated {
		t.Fatalf("unlinked create with the switch off: %d %s, want 201", res.status, res.body)
	}
	if got := w.refusedUploads(); got != 0 {
		t.Fatalf("fresence_tier_refused_total{limit=media_upload} = %v, want 0", got)
	}
}
