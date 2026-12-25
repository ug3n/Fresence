package media_test

import (
	"bytes"
	"io"
	"net/http"
	"strconv"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/protocol/go/chain"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

// endings end the session of anna's phone, a sibling of her first device.
var endings = []struct {
	name string
	end  func(w *world, anna *person, phone testkit.Actor, added chain.SignedLink)
}{
	{"erase", func(w *world, anna *person, _ testkit.Actor, _ chain.SignedLink) {
		if err := w.eraser.Erase(w.t.Context(), anna.actor.Account); err != nil {
			w.t.Fatal(err)
		}
		w.waitForUploadsClosed(anna)
	}},
	{"close", func(w *world, anna *person, _ testkit.Actor, added chain.SignedLink) {
		closing := anna.actor.CloseLink(w.t, 2, added.Link)
		w.appendLink(anna, testkit.LinkToProto(closing))
		w.waitForUploadsClosed(anna)
	}},
	{"revoke", func(w *world, anna *person, phone testkit.Actor, added chain.SignedLink) {
		w.appendLink(anna, testkit.LinkToProto(anna.actor.RevokeLink(w.t, phone, 2, added.Link)))
	}},
}

func (w *world) appendLink(p *person, link *identityv1.SignedLink) {
	w.t.Helper()
	_, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{AccountId: p.actor.Account, SignedLink: link})
	if err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) addPhone(p *person) (testkit.Actor, string, chain.SignedLink) {
	w.t.Helper()
	phone := p.actor.Sibling(w.t, "phone")
	added := p.actor.AddDeviceLink(w.t, phone, 1, p.actor.Genesis().GetLink())
	w.appendLink(p, testkit.LinkToProto(added))
	return phone, w.signIn(phone), added
}

func (w *world) count(query string, args ...any) int {
	w.t.Helper()
	pool, err := pgxpool.New(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	defer pool.Close()
	var n int
	if err := pool.QueryRow(w.t.Context(), query, args...).Scan(&n); err != nil {
		w.t.Fatal(err)
	}
	return n
}

// waitForUploadsClosed waits until account_gone was handled.
func (w *world) waitForUploadsClosed(p *person) {
	w.t.Helper()
	platformtest.Eventually(w.t, "the uploads of the gone account are closed", func() bool {
		return w.count(`SELECT count(*) FROM media.uploads WHERE owner_account = $1 AND finished_at IS NULL`, p.actor.Account) == 0
	})
}

func (w *world) send(method, target, token string, header map[string]string, body io.Reader) <-chan int {
	w.t.Helper()
	req, err := http.NewRequestWithContext(w.t.Context(), method, w.first.app.URL+target, body)
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+token)
	for k, v := range header {
		req.Header.Set(k, v)
	}
	answer := make(chan int, 1)
	go func() {
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			answer <- 0
			return
		}
		defer res.Body.Close()
		answer <- res.StatusCode
	}()
	return answer
}

func (w *world) refusedAsEndedSession(status int, owner *person) {
	w.t.Helper()
	if n := w.count(`SELECT count(*) FROM media.objects WHERE owner_account = $1`, owner.actor.Account); n != 0 {
		w.t.Fatalf("%d objects are stored for the ended session, the request was answered %d", n, status)
	}
	if status != http.StatusUnauthorized {
		w.t.Fatalf("answered %d, want the answer of an ended session", status)
	}
}

func TestAnUploadThatEndsAfterItsSessionIsNotStored(t *testing.T) {
	t.Parallel()
	for _, tc := range endings {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			w := newWorld(t)
			anna := w.register("anna")
			r := w.newRoom(anna)
			phone, token, added := w.addPhone(anna)
			data := payload(1024, 1)
			created := w.tusCreate(w.first, token, int64(len(data)), photoTo(day, r))
			if created.status != http.StatusCreated {
				t.Fatalf("create: %d %s", created.status, created.body)
			}
			body, send := io.Pipe()
			answer := w.send(http.MethodPatch, locationPath(t, created), token, withHeaders(map[string]string{
				"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
			}), body)
			if _, err := send.Write(data[:10]); err != nil {
				t.Fatal(err)
			}
			platformtest.Eventually(t, "the PATCH holds the upload", func() bool {
				held, _ := w.leaseRows()
				return held == 1
			})

			tc.end(w, anna, phone, added)

			if _, err := send.Write(data[10:]); err != nil {
				t.Fatal(err)
			}
			if err := send.Close(); err != nil {
				t.Fatal(err)
			}
			w.refusedAsEndedSession(<-answer, anna)
		})
	}
}

func TestTheJanitorDeletesTheObjectOfAnUploadThatCompletedButCouldNotFinish(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.register("anna")
	r := w.newRoom(anna)
	phone, token, added := w.addPhone(anna)
	data := payload(1024, 1)
	created := w.tusCreate(w.first, token, int64(len(data)), photoTo(day, r))
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	body, send := io.Pipe()
	answer := w.send(http.MethodPatch, locationPath(t, created), token, withHeaders(map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}), body)
	if _, err := send.Write(data[:10]); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the PATCH holds the upload", func() bool {
		held, _ := w.leaseRows()
		return held == 1
	})
	w.appendLink(anna, testkit.LinkToProto(anna.actor.RevokeLink(t, phone, 2, added.Link)))
	if _, err := send.Write(data[10:]); err != nil {
		t.Fatal(err)
	}
	if err := send.Close(); err != nil {
		t.Fatal(err)
	}
	w.refusedAsEndedSession(<-answer, anna)
	if keys := w.objectKeys(); len(keys) != 1 {
		t.Fatalf("the bucket holds objects %v, want the completed one that Finish refused", keys)
	}

	w.clock.Advance(2 * time.Hour)
	w.sweep()

	if objects, rest := w.objectKeys(), platformtest.Keys(t, w.bucket, "uploads/"); len(objects) != 0 || len(rest) != 0 {
		t.Errorf("left in the bucket: %v %v", objects, rest)
	}
	if n := w.count(`SELECT count(*) FROM media.uploads`); n != 0 {
		t.Errorf("%d reservations are left", n)
	}
}

func TestAnUploadCreatedAfterItsSessionEndedIsNotStored(t *testing.T) {
	t.Parallel()
	for _, tc := range endings {
		t.Run(tc.name, func(t *testing.T) {
			t.Parallel()
			w := newWorld(t)
			anna := w.register("anna")
			r := w.newRoom(anna)
			phone, token, added := w.addPhone(anna)
			data := payload(1024, 1)
			entered, release := make(chan struct{}), make(chan struct{})
			hold := func() {
				close(entered)
				<-release
			}
			w.memberHold.Store(&hold)
			answer := w.send(http.MethodPost, "/media/uploads/", token, withHeaders(map[string]string{
				"Upload-Length": strconv.Itoa(len(data)), "Upload-Metadata": photoTo(day, r).header(),
				"Content-Type": "application/offset+octet-stream",
			}), bytes.NewReader(data))
			<-entered

			tc.end(w, anna, phone, added)
			close(release)

			w.refusedAsEndedSession(<-answer, anna)
		})
	}
}
