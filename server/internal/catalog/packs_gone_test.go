package catalog_test

import (
	"encoding/base64"
	"fmt"
	"io"
	"net/http"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

type heldUpload struct {
	t      *testing.T
	send   *io.PipeWriter
	rest   string
	answer chan string
}

// holdPut sends PutPack as p with the body cut short, so the token is already checked and nothing is stored yet.
func (w *world) holdPut(p *person, id []byte) *heldUpload {
	w.t.Helper()
	body, send := io.Pipe()
	req, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost, w.first.app.URL+"/fresence.catalog.v1.PackService/PutPack", body)
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+p.token)
	answer := make(chan string, 1)
	go func() {
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			answer <- err.Error()
			return
		}
		defer res.Body.Close()
		answer <- res.Status
	}()
	payload := fmt.Sprintf(`{"packId":%q,"ciphertext":%q}`, base64.StdEncoding.EncodeToString(id), base64.StdEncoding.EncodeToString([]byte("late")))
	if _, err := io.WriteString(send, payload[:10]); err != nil {
		w.t.Fatal(err)
	}
	time.Sleep(500 * time.Millisecond)
	return &heldUpload{t: w.t, send: send, rest: payload[10:], answer: answer}
}

func (u *heldUpload) finish() string {
	u.t.Helper()
	if _, err := io.WriteString(u.send, u.rest); err != nil {
		u.t.Fatal(err)
	}
	if err := u.send.Close(); err != nil {
		u.t.Fatal(err)
	}
	return <-u.answer
}

func (w *world) refusedAsEndedSession(u *heldUpload, id []byte) {
	w.t.Helper()
	status := u.finish()
	if _, err := w.getPack(id); connect.CodeOf(err) != connect.CodeNotFound {
		w.t.Fatalf("the late pack is stored and served: PutPack answered %q, GetPack error %v", status, err)
	}
	if status != "401 Unauthorized" {
		w.t.Fatalf("PutPack answered %q, want the answer of an ended session", status)
	}
}

func (w *world) waitForNoPack(id []byte) {
	w.t.Helper()
	platformtest.Eventually(w.t, "the packs of the gone account are deleted", func() bool {
		_, err := w.getPack(id)
		return connect.CodeOf(err) == connect.CodeNotFound
	})
}

func TestPackWhoseUploadEndsAfterTheEraseIsNotKept(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	anna := w.register("anna")
	before, late := packID("before"), packID("late")
	if err := w.putPack(anna, before, []byte("stored")); err != nil {
		t.Fatal(err)
	}
	upload := w.holdPut(anna, late)

	if err := w.eraser.Erase(t.Context(), anna.actor.Account); err != nil {
		t.Fatal(err)
	}
	w.waitForNoPack(before)

	w.refusedAsEndedSession(upload, late)
}

func TestPackWhoseUploadEndsAfterTheCloseIsNotKept(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	anna := w.register("anna")
	before, late := packID("before"), packID("late")
	if err := w.putPack(anna, before, []byte("stored")); err != nil {
		t.Fatal(err)
	}
	upload := w.holdPut(anna, late)

	_, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(anna.actor.CloseLink(t, 1, anna.actor.Genesis().GetLink()))})
	if err != nil {
		t.Fatal(err)
	}
	w.waitForNoPack(before)

	w.refusedAsEndedSession(upload, late)
}

func TestPackWhoseUploadEndsAfterItsDeviceIsRevokedIsNotKept(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	anna := w.register("anna")
	phone := anna.actor.Sibling(t, "phone")
	add := anna.actor.AddDeviceLink(t, phone, 1, anna.actor.Genesis().GetLink())
	if _, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(add)}); err != nil {
		t.Fatal(err)
	}
	late := packID("late")
	upload := w.holdPut(w.signIn(phone), late)

	revoke := anna.actor.RevokeLink(t, phone, 2, add.Link)
	if _, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(revoke)}); err != nil {
		t.Fatal(err)
	}

	w.refusedAsEndedSession(upload, late)
}
