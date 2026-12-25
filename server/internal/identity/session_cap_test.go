package identity_test

import (
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestOneDeviceCannotPileUpLiveSessions(t *testing.T) {
	t.Parallel()
	const kept, parallel = 8, 20
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	owner := testkit.NewDevice("owner")
	account := w.create(testkit.NewChain(t), owner)
	live := func() (n int64) {
		w.scan("SELECT count(*) FROM identity.sessions", &n)
		return n
	}
	call := func(token string) error {
		_, err := w.accounts.DeleteStaleKeyPackages(w.as(token), &identityv1.DeleteStaleKeyPackagesRequest{})
		return err
	}

	tokens := make([]string, 0, kept+1)
	for range kept + 1 {
		clock.Advance(time.Second)
		tokens = append(tokens, w.token(owner, account))
	}
	if got := live(); got != kept {
		t.Fatalf("%d sign-ins of one device left %d live sessions, want %d", kept+1, got, kept)
	}
	if code := connect.CodeOf(call(tokens[0])); code != connect.CodeUnauthenticated {
		t.Errorf("a call with the dropped session: got %v, want the code of an expired one", code)
	}
	for _, token := range tokens[1:] {
		if code := connect.CodeOf(call(token)); code == connect.CodeUnauthenticated {
			t.Error("one of the newest sessions is refused")
		}
	}

	clock.Advance(time.Minute)
	nonces := make([][]byte, parallel)
	for i := range nonces {
		res, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
		if err != nil {
			t.Fatal(err)
		}
		nonces[i] = res.GetNonce()
	}
	var wg sync.WaitGroup
	for _, nonce := range nonces {
		wg.Go(func() {
			if _, err := w.redeem(owner, account, nonce, platformtest.Origin); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	if got := live(); got != kept {
		t.Fatalf("%d sign-ins at once left %d live sessions, want %d", parallel, got, kept)
	}
}
