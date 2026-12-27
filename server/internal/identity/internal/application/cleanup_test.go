package application_test

import (
	"bytes"
	"errors"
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

type fakeClock struct{ now time.Time }

func (c *fakeClock) Now() time.Time { return c.now }

type signInOf struct {
	t        *testing.T
	sessions *application.Sessions
	device   testkit.Device
	account  []byte
	origin   string
}

func (u signInOf) challenge() []byte {
	u.t.Helper()
	nonce, err := u.sessions.Challenge(u.t.Context(), []string{"test"})
	if err != nil {
		u.t.Fatal(err)
	}
	return nonce
}

func (u signInOf) signIn(nonce []byte) (application.Session, error) {
	u.t.Helper()
	proof, sig := testkit.Proof(u.t, u.device, u.account, nonce, u.origin)
	return u.sessions.SignIn(u.t.Context(), []string{"test"}, u.device.ID(), proof, sig)
}

func (u signInOf) signedIn(nonce []byte) application.Session {
	u.t.Helper()
	s, err := u.signIn(nonce)
	if err != nil {
		u.t.Fatal(err)
	}
	return s
}

func (u signInOf) authenticates(s application.Session) bool {
	u.t.Helper()
	_, err := u.sessions.Authenticate(u.t.Context(), s.Token)
	if err != nil && !errors.Is(err, platform.ErrInvalidToken) {
		u.t.Fatal(err)
	}
	return err == nil
}

func TestCleanupForgetsExpiredProvisioningMessagesAndKeyPackagesAndKeepsLiveOnes(t *testing.T) {
	t.Parallel()
	pool, err := platform.NewPool(platform.Config{DSN: platformtest.Postgres(t)}, tracenoop.NewTracerProvider())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	start := time.Now()
	clock := &fakeClock{now: start}
	store := infrastructure.NewStore(pool)
	settings := application.Settings{Origin: platformtest.Origin, RegistrationLimit: 100}
	tx := platform.NewTxManager(pool)
	chains := application.NewChain(store, tx, platform.NewOutbox(clock), clock, settings, application.NewRegistration(prometheus.NewRegistry(), store, tx, clock, settings, nil), nil)
	keys := application.NewKeyPackages(store, tx, clock, application.Tuning{})
	provision := application.NewProvision(store, tx, clock, application.Tuning{})
	cleanup := application.NewCleanup(store, clock, slog.New(slog.DiscardHandler))
	networks := []string{"203.0.113.1"}

	owner, claimer := testkit.NewDevice("owner"), testkit.NewDevice("claimer")
	id, err := chains.CreateAccount(t.Context(), testkit.NewChain(t).Sign(owner, testkit.Genesis(owner)), networks, application.Proof{})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := keys.Publish(t.Context(), id, owner.ID(), [][]byte{[]byte("old")}, nil); err != nil {
		t.Fatal(err)
	}
	oldChannel, liveChannel := bytes.Repeat([]byte{1}, 16), bytes.Repeat([]byte{2}, 16)
	if _, err := provision.Send(t.Context(), networks, oldChannel, []byte("old")); err != nil {
		t.Fatal(err)
	}
	clock.now = start.Add(179 * 24 * time.Hour)
	if _, err := keys.Publish(t.Context(), id, owner.ID(), [][]byte{[]byte("live")}, nil); err != nil {
		t.Fatal(err)
	}
	if _, err := provision.Send(t.Context(), networks, liveChannel, []byte("live")); err != nil {
		t.Fatal(err)
	}
	clock.now = start.Add(179*24*time.Hour + 5*time.Minute)

	if err := cleanup.Once(t.Context()); err != nil {
		t.Fatal(err)
	}
	if got, _, err := provision.Receive(t.Context(), networks, oldChannel, 0); err != nil || len(got) != 0 {
		t.Errorf("an expired provisioning message stayed stored: %v %v", got, err)
	}
	if got, _, err := provision.Receive(t.Context(), networks, liveChannel, 0); err != nil || len(got) != 1 {
		t.Errorf("a live provisioning message was swept: %v %v", got, err)
	}
	relayCounts(t, store, len("live")+256)
	clock.now = start.Add(181 * 24 * time.Hour)
	got, err := keys.Claim(t.Context(), id, claimer.ID(), id, [][]byte{owner.ID()})
	if err != nil || len(got) != 1 || string(got[0].KeyPackage) != "live" {
		t.Errorf("claim after the sweep: %v %v, want only the key package younger than its lifetime", got, err)
	}
}

func relayCounts(t *testing.T, store application.ProvisionStore, want int) {
	t.Helper()
	if usage, err := store.ProvisionUsage(t.Context()); err != nil || usage != int64(want) {
		t.Errorf("the relay counts %d bytes, want %d: %v", usage, want, err)
	}
}

func TestCleanupForgetsExpiredSessionsNoncesAndRegistrationsAndKeepsLiveOnes(t *testing.T) {
	t.Parallel()
	pool, err := platform.NewPool(platform.Config{DSN: platformtest.Postgres(t)}, tracenoop.NewTracerProvider())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	start := time.Now()
	clock := &fakeClock{now: start}
	store := infrastructure.NewStore(pool)
	settings := application.Settings{Origin: platformtest.Origin, RegistrationLimit: 1}
	tx := platform.NewTxManager(pool)
	chains := application.NewChain(store, tx, platform.NewOutbox(clock), clock, settings, application.NewRegistration(prometheus.NewRegistry(), store, tx, clock, settings, nil), nil)
	sessions := application.NewSessions(store, tx, clock, settings)
	cleanup := application.NewCleanup(store, clock, slog.New(slog.DiscardHandler))

	owner := testkit.NewDevice("owner")
	const network = "203.0.113.1"
	id, err := chains.CreateAccount(t.Context(), testkit.NewChain(t).Sign(owner, testkit.Genesis(owner)), []string{network}, application.Proof{})
	if err != nil {
		t.Fatal(err)
	}
	other := testkit.NewDevice("other")
	otherGenesis := testkit.NewChain(t).Sign(other, testkit.Genesis(other))
	if _, err := chains.CreateAccount(t.Context(), otherGenesis, []string{network}, application.Proof{}); !errors.As(err, new(application.RegistrationRateLimitedError)) {
		t.Fatalf("a second account from the network within the window: %v, want the registration limit", err)
	}

	user := signInOf{t: t, sessions: sessions, device: owner, account: id, origin: settings.Origin}

	oldSession := user.signedIn(user.challenge())
	unusedOldNonce := user.challenge()
	clock.now = start.Add(25 * time.Hour)
	liveSession := user.signedIn(user.challenge())
	liveNonce := user.challenge()

	if err := cleanup.Once(t.Context()); err != nil {
		t.Fatal(err)
	}

	if user.authenticates(oldSession) {
		t.Error("an expired session authenticates after cleanup")
	}
	if !user.authenticates(liveSession) {
		t.Error("a live session stopped authenticating after cleanup")
	}
	if _, err := user.signIn(unusedOldNonce); !errors.Is(err, application.ErrInvalidProof) {
		t.Errorf("an expired nonce was redeemed: %v", err)
	}
	if _, err := user.signIn(liveNonce); err != nil {
		t.Errorf("a live nonce can no longer be redeemed after cleanup: %v", err)
	}

	clock.now = start.Add(10 * time.Second)
	if user.authenticates(oldSession) {
		t.Error("an expired session came back when the clock moved back: cleanup left it stored")
	}
	if _, err := user.signIn(unusedOldNonce); !errors.Is(err, application.ErrInvalidProof) {
		t.Errorf("an expired nonce came back when the clock moved back: %v", err)
	}
	if _, err := chains.CreateAccount(t.Context(), otherGenesis, []string{network}, application.Proof{}); err != nil {
		t.Errorf("a registration older than the window still counts after cleanup: %v", err)
	}
}
