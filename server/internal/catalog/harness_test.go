package catalog_test

import (
	"context"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/catalog/v1/catalogv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/catalog"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/testkit"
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

type person struct {
	actor testkit.Actor
	token string
}

type replica struct {
	app   *platformtest.TestApp
	packs catalogv1connect.PackServiceClient
}

type world struct {
	t        *testing.T
	deps     platformtest.Deps
	eraser   identity.AccountEraser
	registry *prometheus.Registry
	clock    *fakeClock
	first    *replica
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	options  []fx.Option
}

// newWorld starts one replica; tune changes the config of every replica.
func newWorld(t *testing.T, tune func(*platform.Config), options ...fx.Option) *world {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) {
		c.RegistrationLimit = 1000
		if tune != nil {
			tune(c)
		}
	}
	w := &world{t: t, deps: deps, clock: &fakeClock{now: time.Now()}, options: options}
	w.first = w.start(&w.eraser, &w.registry)
	w.accounts = identityv1connect.NewAccountServiceClient(w.first.app.Client)
	w.sessions = identityv1connect.NewSessionServiceClient(w.first.app.Client)
	return w
}

// start adds a replica on the shared database and bus.
func (w *world) start(populate ...any) *replica {
	w.t.Helper()
	options := append([]fx.Option{
		identity.Module, rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }), catalog.Module,
		fx.Provide(
			func(d rooms.Directory) identity.Rooms { return d },
			func(d identity.DeviceDirectory) catalog.Devices { return d },
		),
		fx.Decorate(func() platform.Clock { return w.clock }),
		fx.Populate(populate...),
	}, w.options...)
	app, err := platformtest.Start(w.t, w.deps, options...)
	if err != nil {
		w.t.Fatal(err)
	}
	return &replica{
		app:   app,
		packs: catalogv1connect.NewPackServiceClient(app.Client),
	}
}

func (w *world) as(token string) context.Context {
	ctx, info := connect.NewClientContext(w.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+token)
	return ctx
}

func (w *world) register(label string) *person {
	w.t.Helper()
	actor := testkit.NewActor(w.t, label)
	if _, err := w.accounts.CreateAccount(w.t.Context(), &identityv1.CreateAccountRequest{Genesis: actor.Genesis()}); err != nil {
		w.t.Fatal(err)
	}
	return w.signIn(actor)
}

func (w *world) signIn(actor testkit.Actor) *person {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: actor.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: actor.Account,
	})
	if err != nil {
		w.t.Fatal(err)
	}
	res, err := w.sessions.SignIn(w.t.Context(), &identityv1.SignInRequest{
		DeviceId: actor.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, actor.Key, proof),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	return &person{actor: actor, token: res.GetToken()}
}
