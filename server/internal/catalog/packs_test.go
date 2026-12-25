package catalog_test

import (
	"bytes"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"strconv"
	"sync"
	"testing"

	"connectrpc.com/connect/v2"

	catalogv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/catalog/v1"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const linkedPackLimit = 200

func packID(label string) []byte {
	sum := sha256.Sum256([]byte("pack/" + label))
	return sum[:]
}

func (w *world) putPack(p *person, id, ciphertext []byte) error {
	w.t.Helper()
	_, err := w.first.packs.PutPack(w.as(p.token), &catalogv1.PutPackRequest{PackId: id, Ciphertext: ciphertext})
	return err
}

func (w *world) getPack(id []byte) ([]byte, error) {
	w.t.Helper()
	res, err := w.first.packs.GetPack(w.t.Context(), &catalogv1.GetPackRequest{PackId: id})
	return res.GetCiphertext(), err
}

func TestPackIsReadWithoutToken(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice := w.register("alice")
	id, ciphertext := packID("shared"), []byte("nonce||ciphertext")
	if err := w.putPack(alice, id, ciphertext); err != nil {
		t.Fatal(err)
	}

	got, err := w.getPack(id)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, ciphertext) {
		t.Fatalf("got %q, want %q", got, ciphertext)
	}
}

// The web page calls GetPack with a plain fetch: a JSON POST, no token, HTTP/1.1.
func TestBrowserReadsPackWithJSONPostOverHTTP1(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice := w.register("alice")
	id, ciphertext := packID("browser"), []byte("sealed pack")
	if err := w.putPack(alice, id, ciphertext); err != nil {
		t.Fatal(err)
	}

	body := `{"packId":"` + base64.StdEncoding.EncodeToString(id) + `"}`
	req, err := http.NewRequestWithContext(t.Context(), http.MethodPost,
		w.first.app.URL+"/fresence.catalog.v1.PackService/GetPack", bytes.NewBufferString(body))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	raw, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}

	if res.StatusCode != http.StatusOK || res.ProtoMajor != 1 {
		t.Fatalf("status %d over HTTP/%d: %s", res.StatusCode, res.ProtoMajor, raw)
	}
	var reply struct {
		Ciphertext string `json:"ciphertext"`
	}
	if err := json.Unmarshal(raw, &reply); err != nil {
		t.Fatal(err)
	}
	got, err := base64.StdEncoding.DecodeString(reply.Ciphertext)
	if err != nil || !bytes.Equal(got, ciphertext) {
		t.Fatalf("got %q (%v), want %q", got, err, ciphertext)
	}
}

func TestPutPackNeedsSignIn(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	_, err := w.first.packs.PutPack(w.t.Context(), &catalogv1.PutPackRequest{PackId: packID("anon"), Ciphertext: []byte{1}})
	if connect.CodeOf(err) != connect.CodeUnauthenticated {
		t.Fatalf("got %v, want Unauthenticated", err)
	}
}

func TestPackSizeLimit(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice := w.register("alice")

	if err := w.putPack(alice, packID("exact"), make([]byte, domain.MaxPackBytes)); err != nil {
		t.Fatalf("80 KiB: %v", err)
	}
	err := w.putPack(alice, packID("over"), make([]byte, domain.MaxPackBytes+1))
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "pack_too_large")
	if _, err := w.getPack(packID("over")); connect.CodeOf(err) != connect.CodeNotFound {
		t.Fatalf("an oversized pack was stored: %v", err)
	}
}

func TestPackRejectsMalformedRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice := w.register("alice")

	platformtest.Expect(t, w.putPack(alice, packID("empty"), nil), connect.CodeInvalidArgument, "pack_empty")
	platformtest.Expect(t, w.putPack(alice, packID("short")[:16], []byte{1}), connect.CodeInvalidArgument, "pack_id_invalid")
	_, err := w.getPack([]byte("short"))
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "pack_id_invalid")
	_, err = w.getPack(packID("missing"))
	platformtest.Expect(t, err, connect.CodeNotFound, "pack_not_found")
}

func TestSameBytesAreStoredAgainOtherBytesAreRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice, bob := w.register("alice"), w.register("bob")
	id := packID("derived")
	if err := w.putPack(alice, id, []byte("first")); err != nil {
		t.Fatal(err)
	}

	if err := w.putPack(alice, id, []byte("first")); err != nil {
		t.Fatalf("the same bytes again: %v", err)
	}
	if err := w.putPack(bob, id, []byte("first")); err != nil {
		t.Fatalf("the same bytes from another account: %v", err)
	}
	platformtest.Expect(t, w.putPack(bob, id, []byte("other")), connect.CodeAlreadyExists, "pack_id_taken")
	got, err := w.getPack(id)
	if err != nil || string(got) != "first" {
		t.Fatalf("got %q (%v), want the first bytes", got, err)
	}
}

func TestPackQuota(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice, bob := w.register("alice"), w.register("bob")
	for i := range linkedPackLimit {
		if err := w.putPack(alice, packID("quota-"+strconv.Itoa(i)), []byte{1}); err != nil {
			t.Fatalf("pack %d: %v", i+1, err)
		}
	}

	platformtest.Expect(t, w.putPack(alice, packID("quota-extra"), []byte{1}), connect.CodeResourceExhausted, "pack_quota")
	if err := w.putPack(alice, packID("quota-0"), []byte{1}); err != nil {
		t.Fatalf("storing an existing pack again at the quota: %v", err)
	}
	if err := w.putPack(bob, packID("quota-extra"), []byte{1}); err != nil {
		t.Fatalf("another account is not limited by alice: %v", err)
	}
}

func TestConcurrentPutsCannotExceedTheQuota(t *testing.T) {
	t.Parallel()
	const free, racers = 5, 20
	w := newWorld(t, nil)
	alice := w.register("alice")
	for i := range linkedPackLimit - free {
		if err := w.putPack(alice, packID("fill-"+strconv.Itoa(i)), []byte{1}); err != nil {
			t.Fatalf("pack %d: %v", i+1, err)
		}
	}

	errs := make([]error, racers)
	var wg sync.WaitGroup
	for i := range racers {
		wg.Go(func() { errs[i] = w.putPack(alice, packID("race-"+strconv.Itoa(i)), []byte{1}) })
	}
	wg.Wait()

	stored := 0
	for i, err := range errs {
		if err == nil {
			stored++
			continue
		}
		if connect.CodeOf(err) != connect.CodeResourceExhausted || platformtest.ErrorInfo(err).GetReason() != "pack_quota" {
			t.Fatalf("racer %d: got %v, want pack_quota", i, err)
		}
	}
	if stored != free {
		t.Fatalf("%d concurrent puts succeeded, want exactly %d", stored, free)
	}
}

func TestTwoAccountsRacingOnOneIdLeaveOneWinner(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice, bob := w.register("alice"), w.register("bob")

	for i := range 20 {
		id := packID("contested-" + strconv.Itoa(i))
		var fromAlice, fromBob error
		var wg sync.WaitGroup
		wg.Go(func() { fromAlice = w.putPack(alice, id, []byte("alice bytes")) })
		wg.Go(func() { fromBob = w.putPack(bob, id, []byte("bob bytes")) })
		wg.Wait()

		if (fromAlice == nil) == (fromBob == nil) {
			t.Fatalf("round %d: alice %v, bob %v, want exactly one winner", i, fromAlice, fromBob)
		}
		loser, winner := fromBob, "alice bytes"
		if fromAlice != nil {
			loser, winner = fromAlice, "bob bytes"
		}
		platformtest.Expect(t, loser, connect.CodeAlreadyExists, "pack_id_taken")
		if got, err := w.getPack(id); err != nil || string(got) != winner {
			t.Fatalf("round %d: stored %q (%v), want the winner's %q", i, got, err, winner)
		}
	}
}

func TestClosedAccountPacksAreDeleted(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice, bob := w.register("alice"), w.register("bob")
	if err := w.putPack(alice, packID("alice"), []byte("a")); err != nil {
		t.Fatal(err)
	}
	if err := w.putPack(bob, packID("bob"), []byte("b")); err != nil {
		t.Fatal(err)
	}

	_, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: alice.actor.Account, SignedLink: testkit.LinkToProto(alice.actor.CloseLink(t, 1, alice.actor.Genesis().GetLink()))})
	if err != nil {
		t.Fatal(err)
	}

	platformtest.Eventually(t, "the closed account's pack is gone", func() bool {
		_, err := w.getPack(packID("alice"))
		return connect.CodeOf(err) == connect.CodeNotFound
	})
	if _, err := w.getPack(packID("bob")); err != nil {
		t.Fatalf("another account's pack: %v", err)
	}
}

func TestErasedAccountPacksAreDeleted(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice, bob := w.register("alice"), w.register("bob")
	if err := w.putPack(alice, packID("alice"), []byte("a")); err != nil {
		t.Fatal(err)
	}
	if err := w.putPack(bob, packID("bob"), []byte("b")); err != nil {
		t.Fatal(err)
	}

	if err := w.eraser.Erase(t.Context(), alice.actor.Account); err != nil {
		t.Fatal(err)
	}

	platformtest.Eventually(t, "the erased account's pack is gone", func() bool {
		_, err := w.getPack(packID("alice"))
		return connect.CodeOf(err) == connect.CodeNotFound
	})
	if _, err := w.getPack(packID("bob")); err != nil {
		t.Fatalf("another account's pack: %v", err)
	}
}
