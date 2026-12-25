package identity_test

import (
	"context"
	"fmt"
	"strings"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type fakeClock struct {
	mu  sync.Mutex
	now time.Time
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *fakeClock) Advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(d)
}

type publishedEvent struct {
	subject string
	payload []byte
}

type eventLog struct {
	mu     sync.Mutex
	events []publishedEvent
}

func (l *eventLog) add(subject string, payload []byte) {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.events = append(l.events, publishedEvent{subject, payload})
}

func (l *eventLog) count(subject string) int {
	l.mu.Lock()
	defer l.mu.Unlock()
	n := 0
	for _, e := range l.events {
		if e.subject == subject {
			n++
		}
	}
	return n
}

func (l *eventLog) waitFor(t *testing.T, subject string, n int) {
	t.Helper()
	platformtest.Eventually(t, fmt.Sprintf("%d %s events", n, subject), func() bool { return l.count(subject) >= n })
}

func eventsModule(log *eventLog) fx.Option {
	var opts []fx.Option
	for _, subject := range []string{
		events.SubjectAccountCreated, events.SubjectChainAppended, events.SubjectDeviceRevoked, events.SubjectAccountGone,
	} {
		opts = append(opts, fx.Provide(fx.Annotate(
			func() platform.Subscription {
				return platform.Subscription{
					Name: "test_" + strings.ReplaceAll(subject, ".", "_"), Subject: subject,
					Handle: func(_ context.Context, payload []byte) error {
						log.add(subject, payload)
						return nil
					},
				}
			}, fx.ResultTags(`group:"subscribers"`))))
	}
	return fx.Options(opts...)
}

type world struct {
	t        *testing.T
	deps     platformtest.Deps
	app      *platformtest.TestApp
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	clock    *fakeClock
}

func tuned(t *testing.T, tune func(*platform.Config)) platformtest.Deps {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) {
		c.RegistrationLimit = 1000
		if tune != nil {
			tune(c)
		}
	}
	return deps
}

func newWorld(t *testing.T) *world {
	t.Helper()
	return newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()})
}

func newWorldOn(t *testing.T, deps platformtest.Deps, clock *fakeClock, extra ...fx.Option) *world {
	t.Helper()
	opts := append([]fx.Option{identity.Module, fx.Decorate(func() platform.Clock { return clock })}, extra...)
	app, err := platformtest.Start(t, deps, opts...)
	if err != nil {
		t.Fatal(err)
	}
	return &world{
		t: t, deps: deps, app: app, clock: clock,
		accounts: identityv1connect.NewAccountServiceClient(app.Client),
		sessions: identityv1connect.NewSessionServiceClient(app.Client),
	}
}

func (w *world) create(c *testkit.Chain, owner testkit.Device) []byte {
	w.t.Helper()
	c.Add(owner, testkit.Genesis(owner))
	res, err := w.accounts.CreateAccount(w.t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(c.Links[0])})
	if err != nil {
		w.t.Fatal(err)
	}
	return res.GetAccountId()
}

// tryAppend signs body on the chain's head and sends it; an accepted link is recorded on the chain.
func (w *world) tryAppend(c *testkit.Chain, signer testkit.Device, body testkit.Body) error {
	w.t.Helper()
	return w.send(c, c.Sign(signer, body))
}

func (w *world) send(c *testkit.Chain, sl chain.SignedLink) error {
	w.t.Helper()
	_, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{AccountId: c.AccountID(), SignedLink: testkit.ToProto(sl)})
	if err == nil {
		c.Record(sl)
	}
	return err
}

func (w *world) mustAppend(c *testkit.Chain, signer testkit.Device, body testkit.Body) {
	w.t.Helper()
	if err := w.tryAppend(c, signer, body); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) signIn(device testkit.Device, account []byte) (string, error) {
	w.t.Helper()
	res, err := w.signInWith(device, account, platformtest.Origin)
	return res.GetToken(), err
}

// signInWith signs a fresh nonce; a nil account leaves the proof's account id empty.
func (w *world) signInWith(device testkit.Device, account []byte, origin string) (*identityv1.SignInResponse, error) {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	return w.redeem(device, account, nonce.GetNonce(), origin)
}

func (w *world) redeem(device testkit.Device, account, nonce []byte, origin string) (*identityv1.SignInResponse, error) {
	w.t.Helper()
	proof, sig := testkit.Proof(w.t, device, account, nonce, origin)
	return w.sessions.SignIn(w.t.Context(), &identityv1.SignInRequest{DeviceId: device.ID(), Proof: proof, Sig: sig})
}

func (w *world) token(device testkit.Device, account []byte) string {
	w.t.Helper()
	token, err := w.signIn(device, account)
	if err != nil {
		w.t.Fatal(err)
	}
	return token
}

func (w *world) as(token string) context.Context {
	ctx, info := connect.NewClientContext(w.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+token)
	return ctx
}

func (w *world) chainOf(account []byte) ([]chain.SignedLink, error) {
	res, err := w.accounts.GetChain(w.t.Context(), &identityv1.GetChainRequest{AccountId: account})
	if err != nil {
		return nil, err
	}
	out := make([]chain.SignedLink, len(res.GetLinks()))
	for i, l := range res.GetLinks() {
		out[i] = testkit.FromProto(l)
	}
	return out, nil
}
