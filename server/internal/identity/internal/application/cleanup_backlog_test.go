package application_test

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	tracenoop "go.opentelemetry.io/otel/trace/noop"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

var errStatementTimeout = errors.New("statement timeout")

// cutOffStore lets the deletes of KeyPackages through until allowed of them ran.
type cutOffStore struct {
	application.Store

	allowed int
	deleted int64
}

func (s *cutOffStore) DeleteKeyPackagesBefore(ctx context.Context, before time.Time, chunk int) (int64, error) {
	if s.allowed == 0 {
		return 0, errStatementTimeout
	}
	s.allowed--
	n, err := s.Store.DeleteKeyPackagesBefore(ctx, before, chunk)
	s.deleted += n
	return n, err //nolint:wrapcheck // passed on as it is
}

func TestABacklogOfExpiredKeyPackagesGoesInPartsAndHoldsUpNoOtherStep(t *testing.T) {
	t.Parallel()
	pool, err := platform.NewPool(platform.Config{DSN: platformtest.Postgres(t)}, tracenoop.NewTracerProvider())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	clock := &fakeClock{now: time.Now()}
	store := &cutOffStore{Store: infrastructure.NewStore(pool), allowed: 1}
	settings := application.Settings{Origin: platformtest.Origin, RegistrationLimit: 100}
	tx := platform.NewTxManager(pool)
	chains := application.NewChain(store, tx, platform.NewOutbox(clock), clock, settings, application.NewRegistration(prometheus.NewRegistry(), store, tx, clock, settings, nil), nil)
	keys := application.NewKeyPackages(store, tx, clock, application.Tuning{})
	provision := application.NewProvision(store, tx, clock, application.Tuning{})
	cleanup := application.NewCleanup(store, clock, slog.New(slog.DiscardHandler))
	networks := []string{"203.0.113.1"}

	const accounts, perDevice, batch = 5, 128, 64
	for i := range accounts {
		owner := testkit.NewDevice(fmt.Sprintf("owner-%d", i))
		id, err := chains.CreateAccount(t.Context(), testkit.NewChain(t).Sign(owner, testkit.Genesis(owner)), networks, application.Proof{})
		if err != nil {
			t.Fatal(err)
		}
		for from := 0; from < perDevice; from += batch {
			packages := make([][]byte, batch)
			for n := range packages {
				packages[n] = fmt.Appendf(nil, "package-%d-%d", i, from+n)
			}
			if _, err := keys.Publish(t.Context(), id, owner.ID(), packages, nil); err != nil {
				t.Fatal(err)
			}
		}
	}
	if _, err := provision.Send(t.Context(), networks, bytes.Repeat([]byte{1}, 16), []byte("old")); err != nil {
		t.Fatal(err)
	}
	clock.now = clock.now.Add(181 * 24 * time.Hour)

	if err := cleanup.Once(t.Context()); !errors.Is(err, errStatementTimeout) {
		t.Fatalf("a sweep with a failed delete: %v, want its error", err)
	}
	if store.deleted == 0 || store.deleted == accounts*perDevice {
		t.Fatalf("the first delete took %d of %d expired key packages, want a part", store.deleted, accounts*perDevice)
	}
	relayCounts(t, store, 0)

	store.allowed = 10
	if err := cleanup.Once(t.Context()); err != nil {
		t.Fatal(err)
	}
	if store.deleted != accounts*perDevice {
		t.Fatalf("%d of %d expired key packages went", store.deleted, accounts*perDevice)
	}
}
