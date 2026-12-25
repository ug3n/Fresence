package rooms_test

import (
	"context"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/protocol/go/mls"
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
	head  uint64
	links [][]byte
}

func (p *person) ref() *roomsv1.DeviceRef {
	return &roomsv1.DeviceRef{AccountId: p.actor.Account, DeviceId: p.actor.Device()}
}

type world struct {
	t        *testing.T
	app      *platformtest.TestApp
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	rooms    roomsv1connect.RoomServiceClient
	janitor  rooms.Janitor
	census   rooms.Census
	clock    *fakeClock
}

func newWorld(t *testing.T, extra ...fx.Option) *world {
	t.Helper()
	return newWorldTuned(t, nil, extra...)
}

func newWorldTuned(t *testing.T, tune func(*platform.Config), extra ...fx.Option) *world {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) {
		c.RegistrationLimit = 1000
		if tune != nil {
			tune(c)
		}
	}
	w := &world{t: t, clock: &fakeClock{now: time.Now()}}
	app, err := platformtest.Start(t, deps, append([]fx.Option{
		identity.Module, rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }),
		fx.Provide(func(d rooms.Directory) identity.Rooms { return d }),
		fx.Decorate(func() platform.Clock { return w.clock }),
		fx.Populate(&w.janitor, &w.census),
	}, extra...)...)
	if err != nil {
		t.Fatal(err)
	}
	w.app = app
	w.accounts = identityv1connect.NewAccountServiceClient(app.Client)
	w.sessions = identityv1connect.NewSessionServiceClient(app.Client)
	w.rooms = roomsv1connect.NewRoomServiceClient(app.Client)
	return w
}

func (w *world) register(label string) *person {
	w.t.Helper()
	actor := testkit.NewActor(w.t, label)
	if _, err := w.accounts.CreateAccount(w.t.Context(), &identityv1.CreateAccountRequest{Genesis: actor.Genesis()}); err != nil {
		w.t.Fatal(err)
	}
	p := &person{actor: actor, links: [][]byte{actor.Genesis().GetLink()}}
	w.signIn(p)
	return p
}

func (w *world) signIn(p *person) {
	w.t.Helper()
	w.clock.Advance(time.Second)
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: p.actor.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: p.actor.Account,
	})
	if err != nil {
		w.t.Fatal(err)
	}
	res, err := w.sessions.SignIn(w.t.Context(), &identityv1.SignInRequest{
		DeviceId: p.actor.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, p.actor.Key, proof),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	p.token = res.GetToken()
}

func (w *world) sibling(p *person, label string) *person {
	w.t.Helper()
	other := p.actor.Sibling(w.t, label)
	link := p.actor.AddDeviceLink(w.t, other, p.head+1, p.links[len(p.links)-1])
	if _, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{
		AccountId: p.actor.Account, SignedLink: testkit.LinkToProto(link),
	}); err != nil {
		w.t.Fatal(err)
	}
	p.head++
	p.links = append(p.links, link.Link)
	s := &person{actor: other, head: p.head, links: p.links}
	w.signIn(s)
	return s
}

func (w *world) closeAccount(p *person) {
	w.t.Helper()
	link := p.actor.CloseLink(w.t, p.head+1, p.links[len(p.links)-1])
	if _, err := w.accounts.AppendLink(w.as(p), &identityv1.AppendLinkRequest{
		AccountId: p.actor.Account, SignedLink: testkit.LinkToProto(link),
	}); err != nil {
		w.t.Fatal(err)
	}
	p.head++
	p.links = append(p.links, link.Link)
}

func (w *world) as(p *person) context.Context {
	ctx, info := connect.NewClientContext(w.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+p.token)
	return ctx
}

func groupID(label string) []byte {
	id := make([]byte, 32)
	copy(id, label)
	return id
}

func privateMessage(group []byte, epoch uint64, content uint8) []byte {
	return testkit.MLSMessage(group, epoch, content)
}

func (w *world) newGroup(p *person, label string) []byte {
	w.t.Helper()
	id := groupID(label)
	if _, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: id}); err != nil {
		w.t.Fatal(err)
	}
	return id
}

func (w *world) commit(p *person, group []byte, epoch uint64, add, remove []*person) (*roomsv1.SendCommitResponse, error) {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	return w.commitNow(p, group, epoch, add, remove)
}

func (w *world) commitNow(p *person, group []byte, epoch uint64, add, remove []*person) (*roomsv1.SendCommitResponse, error) {
	w.t.Helper()
	req := &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: epoch, Commit: privateMessage(group, epoch, mls.ContentCommit), Meta: &roomsv1.Meta{},
	}
	for _, a := range add {
		req.Meta.Added = append(req.Meta.Added, a.ref())
		req.Welcomes = append(req.Welcomes, &roomsv1.WelcomeSend{To: a.ref(), KeyPackageRef: []byte("kp-" + string(a.actor.Account[:4])), Welcome: []byte("welcome")})
	}
	for _, r := range remove {
		req.Meta.Removed = append(req.Meta.Removed, r.ref())
	}
	return w.rooms.SendCommit(w.as(p), req)
}

// mustCommit commits and lets every added device acknowledge its Welcome as joined, as a client that joined would.
func (w *world) mustCommit(p *person, group []byte, epoch uint64, add, remove []*person) {
	w.t.Helper()
	w.mustCommitUnjoined(p, group, epoch, add, remove)
	for _, a := range add {
		w.ackWelcomes(a, true)
	}
}

func (w *world) mustCommitUnjoined(p *person, group []byte, epoch uint64, add, remove []*person) {
	w.t.Helper()
	if _, err := w.commit(p, group, epoch, add, remove); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) ackWelcomes(p *person, joined bool) {
	w.t.Helper()
	got, err := w.rooms.GetWelcomes(w.as(p), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	req := &roomsv1.AckWelcomesRequest{}
	for _, welcome := range got.GetWelcomes() {
		if joined {
			req.JoinedIds = append(req.JoinedIds, welcome.GetId())
		} else {
			req.RejectedIds = append(req.RejectedIds, welcome.GetId())
		}
	}
	if _, err := w.rooms.AckWelcomes(w.as(p), req); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) send(p *person, group []byte, epoch uint64, content uint8) (*roomsv1.SendMessageResponse, error) {
	w.t.Helper()
	return w.rooms.SendMessage(w.as(p), &roomsv1.SendMessageRequest{GroupId: group, Epoch: epoch, Message: privateMessage(group, epoch, content)})
}

func (w *world) log(p *person, group []byte, after uint64) (*roomsv1.GetLogResponse, error) {
	w.t.Helper()
	return w.rooms.GetLog(w.as(p), &roomsv1.GetLogRequest{GroupId: group, AfterSeq: after})
}
