package identity_test

import (
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strconv"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/playintegrity"
	"github.com/ug3n/Fresence/server/internal/platform"
)

func tokenWorld(t *testing.T, callTimeout time.Duration, log *slog.Logger, tokenEndpoint http.HandlerFunc) *world {
	t.Helper()
	google := httptest.NewServer(tokenEndpoint)
	t.Cleanup(google.Close)
	account := playServiceAccount(t)
	deps := proofDeps(t, "required")
	base := deps.Tune
	deps.Tune = func(c *platform.Config) {
		base(c)
		c.UnaryTimeout = time.Second
	}
	provide := fx.Provide(func(c platform.Clock) (identity.IntegrityVerifier, error) {
		return playintegrity.New(account, playPackage, &http.Client{Timeout: callTimeout}, c, log,
			playintegrity.WithEndpoint(google.URL), playintegrity.WithTokenURL(google.URL+"/token"))
	})
	return newWorldOn(t, deps, &fakeClock{now: time.Now()}, provide)
}

func TestAFailedTokenRefreshIsNotRepeatedByEveryRegistration(t *testing.T) {
	t.Parallel()
	var refreshes atomic.Int32
	w := tokenWorld(t, 5*time.Second, slog.New(slog.DiscardHandler), func(rw http.ResponseWriter, _ *http.Request) {
		refreshes.Add(1)
		rw.WriteHeader(http.StatusInternalServerError)
	})
	for i, want := range []int32{1, 1, 2} {
		if i == 2 {
			w.clock.Advance(playintegrity.OutageRetry)
		}
		status, body := w.post(newGenesis(t, "down"+strconv.Itoa(i)), integrityNetwork, integrityProof("x"))
		mustRefuse(t, status, body, http.StatusServiceUnavailable, unavailableCode)
		if got := refreshes.Load(); got != want {
			t.Fatalf("registration %d left the token endpoint asked %d times, want %d", i+1, got, want)
		}
	}
}

func TestRegistrationsDoNotQueuePastTheirDeadlineWhileGoogleHangs(t *testing.T) {
	t.Parallel()
	const callers, callTimeout, bound = 30, 5 * time.Second, 4 * time.Second
	w := tokenWorld(t, callTimeout, slog.New(slog.DiscardHandler), func(_ http.ResponseWriter, r *http.Request) {
		_, _ = io.Copy(io.Discard, r.Body)
		<-r.Context().Done()
	})
	took := make([]time.Duration, callers)
	var wg sync.WaitGroup
	for i := range callers {
		genesis := newGenesis(t, "hang"+strconv.Itoa(i))
		wg.Go(func() {
			start := time.Now()
			_, _ = w.post(genesis, fmt.Sprintf("203.0.113.%d", i+1), integrityProof("x"))
			took[i] = time.Since(start)
		})
	}
	wg.Wait()
	late, longest := 0, time.Duration(0)
	for _, d := range took {
		longest = max(longest, d)
		if d > bound {
			late++
		}
	}
	if late > 0 {
		t.Fatalf("%d of %d registrations were held past %s with a deadline of 1s, the longest for %s", late, callers, bound, longest)
	}
}
