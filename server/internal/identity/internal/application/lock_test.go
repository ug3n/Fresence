package application_test

import (
	"context"
	"errors"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	tracenoop "go.opentelemetry.io/otel/trace/noop"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const blockedFor = 300 * time.Millisecond

// gatedStore parks the transaction that calls the operation named in holdAfter once the real
// store finished it: the transaction keeps its locks and has not committed.
type gatedStore struct {
	application.Store
	holdAfter string
	once      sync.Once
	linkReads atomic.Int64
	reached   chan struct{}
	release   chan struct{}
}

func (g *gatedStore) Links(ctx context.Context, id []byte, after int64) ([]chain.SignedLink, error) {
	g.linkReads.Add(1)
	return g.Store.Links(ctx, id, after) //nolint:wrapcheck // a test double passes the store's error through
}

func (g *gatedStore) gate(op string) {
	if op != g.holdAfter {
		return
	}
	g.once.Do(func() { close(g.reached) })
	<-g.release
}

func (g *gatedStore) DeleteDeviceSessions(ctx context.Context, account, device []byte) error {
	err := g.Store.DeleteDeviceSessions(ctx, account, device)
	g.gate("revoke")
	return err
}

func (g *gatedStore) DeleteAccountKeyPackages(ctx context.Context, account []byte) error {
	err := g.Store.DeleteAccountKeyPackages(ctx, account)
	g.gate("close")
	return err
}

func (g *gatedStore) DeleteDeviceOwners(ctx context.Context, account []byte) error {
	err := g.Store.DeleteDeviceOwners(ctx, account)
	g.gate("erase")
	return err
}

type lockWorld struct {
	t        *testing.T
	chains   *application.Chain
	sessions *application.Sessions
	keys     *application.KeyPackages
	gate     *gatedStore
	owner    testkit.Device
	chain    *testkit.Chain
	id       []byte
}

func newLockWorld(t *testing.T, holdAfter string) *lockWorld {
	t.Helper()
	pool, err := platform.NewPool(platform.Config{DSN: platformtest.Postgres(t)}, tracenoop.NewTracerProvider())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	gate := &gatedStore{Store: infrastructure.NewStore(pool), holdAfter: holdAfter, reached: make(chan struct{}), release: make(chan struct{})}
	t.Cleanup(gate.releaseAll)
	clock := &fakeClock{now: time.Now()}
	settings := application.Settings{Origin: platformtest.Origin, RegistrationLimit: 100}
	tx := platform.NewTxManager(pool)
	w := &lockWorld{
		t:        t,
		chains:   application.NewChain(gate, tx, platform.NewOutbox(clock), clock, settings, application.NewRegistration(prometheus.NewRegistry(), gate, tx, clock, settings, nil), nil),
		sessions: application.NewSessions(gate, tx, clock, settings),
		keys:     application.NewKeyPackages(gate, tx, clock, application.Tuning{}),
		gate:     gate,
		owner:    testkit.NewDevice("owner"),
		chain:    testkit.NewChain(t),
	}
	w.chain.Add(w.owner, testkit.Genesis(w.owner))
	w.id, err = w.chains.CreateAccount(t.Context(), w.chain.Links[0], []string{"203.0.113.1"}, application.Proof{})
	if err != nil {
		t.Fatal(err)
	}
	return w
}

func (g *gatedStore) releaseAll() {
	select {
	case <-g.release:
	default:
		close(g.release)
	}
}

func (w *lockWorld) append(signer testkit.Device, body testkit.Body) {
	w.t.Helper()
	sl := w.chain.Sign(signer, body)
	if _, err := w.chains.AppendLink(w.t.Context(), []string{"203.0.113.1"}, w.id, sl); err != nil {
		w.t.Fatal(err)
	}
	w.chain.Record(sl)
}

// startHeld appends a link that parks after the operation named in holdAfter and returns the
// channel of its result; it returns once the append holds its locks uncommitted.
func (w *lockWorld) startHeld(signer testkit.Device, body testkit.Body) <-chan error {
	w.t.Helper()
	sl := w.chain.Sign(signer, body)
	return w.hold(func(ctx context.Context) error {
		_, err := w.chains.AppendLink(ctx, []string{"203.0.113.1"}, w.id, sl)
		return err
	})
}

// hold runs a write that parks at the gate and returns the channel of its result once it got there.
func (w *lockWorld) hold(write func(context.Context) error) <-chan error {
	w.t.Helper()
	done := make(chan error, 1)
	go func() { done <- write(w.t.Context()) }()
	select {
	case <-w.gate.reached:
	case <-time.After(10 * time.Second):
		w.t.Fatal("the held write never reached its gate")
	}
	return done
}

// outcome is what a call returned, or that it was still waiting after blockedFor.
type outcome[T any] struct {
	value    T
	err      error
	finished bool
}

func run[T any](f func() (T, error)) <-chan outcome[T] {
	out := make(chan outcome[T], 1)
	go func() {
		v, err := f()
		out <- outcome[T]{value: v, err: err, finished: true}
	}()
	return out
}

// finishAfterRelease waits blockedFor for the call, releases the held append, then returns the call's result
// and whether it had already finished while the append was held.
func finishAfterRelease[T any](w *lockWorld, call <-chan outcome[T], held <-chan error) (res outcome[T], finishedWhileHeld bool) {
	w.t.Helper()
	select {
	case res = <-call:
		finishedWhileHeld = true
	case <-time.After(blockedFor):
	}
	w.gate.releaseAll()
	if err := <-held; err != nil {
		w.t.Fatalf("the held write failed: %v", err)
	}
	if !finishedWhileHeld {
		res = <-call
	}
	return res, finishedWhileHeld
}

// signIn signs a fresh nonce for the world's account, or with an empty account id unless signed.
func (w *lockWorld) signIn(device testkit.Device, signed bool) <-chan outcome[application.Session] {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), []string{"test"})
	if err != nil {
		w.t.Fatal(err)
	}
	var account []byte
	if signed {
		account = w.id
	}
	proof, sig := testkit.Proof(w.t, device, account, nonce, platformtest.Origin)
	return run(func() (application.Session, error) {
		return w.sessions.SignIn(w.t.Context(), []string{"test"}, device.ID(), proof, sig)
	})
}

var proofAccounts = []struct {
	name   string
	signed bool
}{{"signed account", true}, {"empty account id", false}}

func TestSignInRacingARevokeOfItsDeviceIsRefused(t *testing.T) {
	t.Parallel()
	for _, pa := range proofAccounts {
		t.Run(pa.name, func(t *testing.T) {
			t.Parallel()
			w := newLockWorld(t, "revoke")
			peer := testkit.NewDevice("peer")
			w.append(w.owner, testkit.AddDevice(peer))

			held := w.startHeld(w.owner, testkit.Revoke(peer))
			res, whileHeld := finishAfterRelease(w, w.signIn(peer, pa.signed), held)
			if !errors.Is(res.err, application.ErrInvalidProof) {
				t.Fatalf("sign-in of a device revoked in a concurrent append: got token %q, error %v, want ErrInvalidProof (finished while the revoke was uncommitted: %v)",
					res.value.Token, res.err, whileHeld)
			}
		})
	}
}

func TestSignInRacingCloseIsRefused(t *testing.T) {
	t.Parallel()
	for _, pa := range proofAccounts {
		t.Run(pa.name, func(t *testing.T) {
			t.Parallel()
			w := newLockWorld(t, "close")

			held := w.startHeld(w.owner, testkit.Close())
			res, whileHeld := finishAfterRelease(w, w.signIn(w.owner, pa.signed), held)
			if !errors.Is(res.err, application.ErrInvalidProof) {
				t.Fatalf("sign-in to an account closed in a concurrent append: got token %q, error %v, want ErrInvalidProof (finished while the close was uncommitted: %v)",
					res.value.Token, res.err, whileHeld)
			}
		})
	}
}

func TestSignInRacingEraseIsRefused(t *testing.T) {
	t.Parallel()
	for _, pa := range proofAccounts {
		t.Run(pa.name, func(t *testing.T) {
			t.Parallel()
			w := newLockWorld(t, "erase")

			held := w.hold(func(ctx context.Context) error { return w.chains.Erase(ctx, w.id) })
			res, whileHeld := finishAfterRelease(w, w.signIn(w.owner, pa.signed), held)
			if !errors.Is(res.err, application.ErrInvalidProof) {
				t.Fatalf("sign-in to an account erased concurrently: got token %q, error %v, want ErrInvalidProof (finished while the erase was uncommitted: %v)",
					res.value.Token, res.err, whileHeld)
			}
		})
	}
}

func TestPublishKeyPackagesRacingCloseStoresNothing(t *testing.T) {
	t.Parallel()
	w := newLockWorld(t, "close")

	held := w.startHeld(w.owner, testkit.Close())
	publish := run(func() (uint64, error) {
		stock, err := w.keys.Publish(t.Context(), w.id, w.owner.ID(), [][]byte{[]byte("late key package")}, nil)
		return uint64(stock), err
	})
	res, whileHeld := finishAfterRelease(w, publish, held)
	if !errors.Is(res.err, application.ErrAccountClosed) {
		t.Fatalf("publish racing a close: got stock %d, error %v, want ErrAccountClosed (finished while the close was uncommitted: %v)", res.value, res.err, whileHeld)
	}
}

func TestClaimRacingRevokeHandsOutNothing(t *testing.T) {
	t.Parallel()
	w := newLockWorld(t, "revoke")
	second := testkit.NewDevice("second")
	w.append(w.owner, testkit.AddDevice(second))
	if _, err := w.keys.Publish(t.Context(), w.id, second.ID(), [][]byte{[]byte("kp")}, nil); err != nil {
		t.Fatal(err)
	}

	held := w.startHeld(w.owner, testkit.Revoke(second))
	claim := run(func() (uint64, error) {
		got, err := w.keys.Claim(t.Context(), w.id, w.owner.ID(), w.id, [][]byte{second.ID()})
		return uint64(len(got)), err
	})
	res, whileHeld := finishAfterRelease(w, claim, held)
	if res.err != nil || res.value != 0 {
		t.Fatalf("claim racing a revoke: got %d key packages, error %v, want none (finished while the revoke was uncommitted: %v)", res.value, res.err, whileHeld)
	}
}

func TestBadSignatureIsRefusedWithoutWaitingForTheAccountLock(t *testing.T) {
	t.Parallel()
	w := newLockWorld(t, "close")
	forged := w.chain.Sign(w.owner, testkit.AddDevice(testkit.NewDevice("late")))
	forged.Sig[0] ^= 1

	held := w.startHeld(w.owner, testkit.Close())
	call := run(func() (uint64, error) { return w.chains.AppendLink(t.Context(), []string{"203.0.113.1"}, w.id, forged) })
	res, whileHeld := finishAfterRelease(w, call, held)
	var violation *chain.Violation
	if !errors.As(res.err, &violation) || violation.Rule != chain.RuleSignature {
		t.Fatalf("forged link: got %v, want the signature rule", res.err)
	}
	if !whileHeld {
		t.Fatal("a link with a bad signature waited for the account lock")
	}
}
