package delivery_test

import (
	"bytes"
	"context"
	"fmt"
	"slices"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/delivery"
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

type pushAnswer struct {
	gone bool
	err  error
	hang <-chan struct{}
}

type recordingSender struct {
	mu      sync.Mutex
	tokens  []string
	answers map[string]pushAnswer
}

func (s *recordingSender) Push(ctx context.Context, token string) (bool, error) {
	s.mu.Lock()
	s.tokens = append(s.tokens, token)
	a := s.answers[token]
	s.mu.Unlock()
	if a.hang != nil {
		select {
		case <-a.hang:
		case <-ctx.Done():
			return false, fmt.Errorf("push: %w", ctx.Err())
		}
	}
	return a.gone, a.err
}

func (s *recordingSender) answer(token string, a pushAnswer) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.answers == nil {
		s.answers = map[string]pushAnswer{}
	}
	s.answers[token] = a
}

func (s *recordingSender) pushed() []string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return slices.Clone(s.tokens)
}

type person struct {
	actor testkit.Actor
	token string
	head  uint64
	links [][]byte
}

type world struct {
	t          *testing.T
	sender     *recordingSender
	registry   *prometheus.Registry
	app        *platformtest.TestApp
	deps       platformtest.Deps
	withSender bool
	eraser     identity.AccountEraser
	clock      *fakeClock
	accounts   identityv1connect.AccountServiceClient
	sessions   identityv1connect.SessionServiceClient
	rooms      roomsv1connect.RoomServiceClient
	delivery   deliveryv1connect.DeliveryServiceClient
	epochs     map[string]uint64
}

func newWorld(t *testing.T) *world {
	t.Helper()
	return startWorld(t, true)
}

func (w *world) options(withSender bool, registry **prometheus.Registry) []fx.Option {
	options := []fx.Option{
		identity.Module, rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }), delivery.Module,
		fx.Decorate(func() platform.Clock { return w.clock }),
		fx.Populate(registry),
		fx.Provide(
			func(d identity.DeviceDirectory) delivery.Devices { return d },
			func(d rooms.Directory) delivery.Rooms { return d },
			func(c identity.ChainHeads) delivery.Chains { return c },
			func() *delivery.Tuning {
				return &delivery.Tuning{Heartbeat: 100 * time.Millisecond, Sweep: 50 * time.Millisecond}
			},
		),
	}
	if withSender {
		options = append(options, fx.Provide(func() delivery.PushSender { return w.sender }))
	}
	return options
}

func startWorld(t *testing.T, withSender bool, extra ...fx.Option) *world {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) { c.RegistrationLimit = 1000 }
	w := &world{t: t, deps: deps, withSender: withSender, sender: &recordingSender{}, clock: &fakeClock{now: time.Now()}, epochs: map[string]uint64{}}
	options := append(append(w.options(withSender, &w.registry), fx.Populate(&w.eraser)), extra...)
	app, err := platformtest.Start(t, deps, options...)
	w.app = app
	if err != nil {
		t.Fatal(err)
	}
	w.accounts = identityv1connect.NewAccountServiceClient(app.Client)
	w.sessions = identityv1connect.NewSessionServiceClient(app.Client)
	w.rooms = roomsv1connect.NewRoomServiceClient(app.Client)
	w.delivery = deliveryv1connect.NewDeliveryServiceClient(app.Client)
	return w
}

func (w *world) register(label string) *person {
	w.t.Helper()
	actor := testkit.NewActor(w.t, label)
	if _, err := w.accounts.CreateAccount(w.t.Context(), &identityv1.CreateAccountRequest{Genesis: actor.Genesis()}); err != nil {
		w.t.Fatal(err)
	}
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
	return &person{actor: actor, token: res.GetToken(), links: [][]byte{actor.Genesis().GetLink()}}
}

func (w *world) as(p *person) context.Context {
	ctx, info := connect.NewClientContext(w.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+p.token)
	return ctx
}

func (w *world) newGroup(owner *person, label string) []byte {
	w.t.Helper()
	gid := make([]byte, 32)
	copy(gid, label)
	if _, err := w.rooms.CreateGroup(w.as(owner), &roomsv1.CreateGroupRequest{GroupId: gid}); err != nil {
		w.t.Fatal(err)
	}
	return gid
}

func (w *world) add(group []byte, by, joiner *person) {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	epoch := w.epochs[string(group)]
	ref := &roomsv1.DeviceRef{AccountId: joiner.actor.Account, DeviceId: joiner.actor.Device()}
	_, err := w.rooms.SendCommit(w.as(by), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: epoch, Commit: testkit.MLSMessage(group, epoch, testkit.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{ref}},
		Welcomes: []*roomsv1.WelcomeSend{{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}},
	})
	if err != nil {
		w.t.Fatal(err)
	}
	ackJoined(w.as(joiner), w.t, w.rooms)
	w.epochs[string(group)] = epoch + 1
}

func (w *world) send(group []byte, from *person) uint64 {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	epoch := w.epochs[string(group)]
	res, err := w.rooms.SendMessage(w.as(from), &roomsv1.SendMessageRequest{
		GroupId: group, Epoch: epoch, Message: testkit.MLSMessage(group, epoch, testkit.ContentApplication),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	return res.GetSeq()
}

type feed struct {
	t      *testing.T
	mu     sync.Mutex
	msgs   []*deliveryv1.SubscribeResponse
	err    error
	cancel context.CancelFunc
	done   chan struct{}
}

func (w *world) subscribe(p *person) *feed { return w.subscribeAs(p, false) }

func (w *world) subscribeAs(p *person, present bool) *feed {
	return w.subscribeVia(w.delivery, p, present)
}

func (w *world) subscribeVia(client deliveryv1connect.DeliveryServiceClient, p *person, present bool) *feed {
	w.t.Helper()
	return w.open(client, p, present, func() {})
}

// subscribeAnswering is the stream of a live app: every heartbeat is answered with the flags of the stream.
func (w *world) subscribeAnswering(p *person, present bool, answers deliveryv1connect.DeliveryServiceClient) *feed {
	w.t.Helper()
	return w.open(w.delivery, p, present, func() {
		_, _ = answers.SetPresence(w.as(p), &deliveryv1.SetPresenceRequest{Present: present})
	})
}

func (w *world) open(client deliveryv1connect.DeliveryServiceClient, p *person, present bool, onHeartbeat func()) *feed {
	w.t.Helper()
	ctx, cancel := context.WithCancel(w.as(p))
	w.t.Cleanup(cancel)
	stream, err := client.Subscribe(ctx, &deliveryv1.SubscribeRequest{Present: present})
	if err != nil {
		w.t.Fatal(err)
	}
	f := &feed{t: w.t, cancel: cancel, done: make(chan struct{})}
	go func() {
		defer close(f.done)
		for {
			m, err := stream.Receive()
			if err != nil {
				f.mu.Lock()
				f.err = err
				f.mu.Unlock()
				return
			}
			f.mu.Lock()
			f.msgs = append(f.msgs, m)
			f.mu.Unlock()
			if m.GetHeartbeat() != nil {
				onHeartbeat()
			}
		}
	}()
	return f
}

func (f *feed) waitOpen() {
	f.t.Helper()
	platformtest.Eventually(f.t, "the stream's first heartbeat", func() bool {
		f.mu.Lock()
		defer f.mu.Unlock()
		return slices.ContainsFunc(f.msgs, func(m *deliveryv1.SubscribeResponse) bool { return m.GetHeartbeat() != nil })
	})
}

func (f *feed) waitForLog(what string, group []byte, seq uint64) {
	f.t.Helper()
	platformtest.Eventually(f.t, what, func() bool {
		f.mu.Lock()
		defer f.mu.Unlock()
		return slices.ContainsFunc(f.msgs, func(m *deliveryv1.SubscribeResponse) bool {
			item := m.GetGroupLog()
			return item != nil && bytes.Equal(item.GetGroupId(), group) && item.GetSeq() == seq
		})
	})
}

func TestOpeningAStreamNamesEveryGroupOfTheAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	first, second := w.newGroup(alice, "first"), w.newGroup(alice, "second")
	w.add(first, alice, bob)
	other := w.newGroup(alice, "alone")

	f := w.subscribe(bob)
	f.waitForLog("the group bob belongs to", first, 0)
	time.Sleep(300 * time.Millisecond)
	f.mu.Lock()
	defer f.mu.Unlock()
	for _, m := range f.msgs {
		if id := m.GetGroupLog().GetGroupId(); bytes.Equal(id, second) || bytes.Equal(id, other) {
			t.Fatalf("bob's stream names a group he is not in: %x", id)
		}
	}
}

func TestMessageReachesTheStreamOfEveryMemberWithItsSeq(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "friends")
	w.add(group, alice, bob)
	bobFeed, carolFeed := w.subscribe(bob), w.subscribe(carol)
	bobFeed.waitForLog("bob's open", group, 0)

	seq := w.send(group, alice)
	bobFeed.waitForLog("the message on bob's stream", group, seq)
	time.Sleep(300 * time.Millisecond)
	carolFeed.mu.Lock()
	defer carolFeed.mu.Unlock()
	if slices.ContainsFunc(carolFeed.msgs, func(m *deliveryv1.SubscribeResponse) bool { return m.GetGroupLog().GetSeq() == seq }) {
		t.Fatal("a stranger's stream got the group's log item")
	}
}

func TestAMemberAddedByACommitHearsTheGroupWithoutReopening(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "late")
	f := w.subscribe(bob)
	f.waitOpen()
	w.add(group, alice, bob)
	f.waitForLog("the join, to fetch the group", group, 0)
	seq := w.send(group, alice)
	f.waitForLog("a message after the join", group, seq)
}

func (w *world) setTarget(p *person, token string) {
	w.t.Helper()
	if _, err := w.delivery.SetPushTarget(w.as(p), &deliveryv1.SetPushTargetRequest{
		Provider: deliveryv1.PushProvider_PUSH_PROVIDER_FCM, Token: token,
	}); err != nil {
		w.t.Fatal(err)
	}
}

func TestWakePushGoesToADeviceWithATargetAndNoStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "wake")
	w.add(group, alice, bob)
	w.add(group, alice, carol)
	f := w.subscribe(carol)
	f.waitForLog("carol's open", group, 0)
	time.Sleep(500 * time.Millisecond)
	w.setTarget(bob, "bob-token")
	w.setTarget(carol, "carol-token")

	w.send(group, alice)
	platformtest.Eventually(t, "bob's push", func() bool { return slices.Contains(w.sender.pushed(), "bob-token") })
	if slices.Contains(w.sender.pushed(), "carol-token") {
		t.Fatal("carol streams and got a push as well")
	}
}

func (w *world) invite(group []byte, by, invitee *person) uint64 {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	epoch := w.epochs[string(group)]
	ref := &roomsv1.DeviceRef{AccountId: invitee.actor.Account, DeviceId: invitee.actor.Device()}
	res, err := w.rooms.SendCommit(w.as(by), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: epoch, Commit: testkit.MLSMessage(group, epoch, testkit.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{ref}},
		Welcomes: []*roomsv1.WelcomeSend{{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}},
	})
	if err != nil {
		w.t.Fatal(err)
	}
	w.epochs[string(group)] = epoch + 1
	return res.GetSeq()
}

func TestAnInviteeWhoIsPendingGetsAPushForItsOwnInvite(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "invitewake")
	w.setTarget(bob, "bob-token")

	w.invite(group, alice, bob)

	platformtest.Eventually(t, "bob's push for the invite", func() bool { return slices.Contains(w.sender.pushed(), "bob-token") })
}

func TestAnInviteeWhoIsPendingGetsAStreamNoticeForItsOwnInvite(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "invitenotice")
	f := w.subscribe(bob)
	f.waitOpen()

	seq := w.invite(group, alice, bob)

	f.waitForLog("the invite on bob's stream before his ack", group, seq)
}

func TestClearedPushTargetIsNotWoken(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	w.setTarget(bob, "bob-token")
	w.setTarget(carol, "carol-token")
	if _, err := w.delivery.ClearPushTarget(w.as(bob), &deliveryv1.ClearPushTargetRequest{}); err != nil {
		t.Fatal(err)
	}
	group := w.newGroup(alice, "cleared")
	w.add(group, alice, bob)
	w.add(group, alice, carol)

	w.send(group, alice)
	platformtest.Eventually(t, "carol's push", func() bool { return slices.Contains(w.sender.pushed(), "carol-token") })
	time.Sleep(300 * time.Millisecond)
	if slices.Contains(w.sender.pushed(), "bob-token") {
		t.Fatal("a cleared target was woken")
	}
}

func TestMalformedPushTargetIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	for name, req := range map[string]*deliveryv1.SetPushTargetRequest{
		"no provider": {Token: "token"},
		"no token":    {Provider: deliveryv1.PushProvider_PUSH_PROVIDER_FCM},
	} {
		_, err := w.delivery.SetPushTarget(w.as(bob), req)
		platformtest.Expect(t, err, connect.CodeInvalidArgument, "invalid_push_target")
		_ = name
	}
}

func ackJoined(ctx context.Context, t *testing.T, client roomsv1connect.RoomServiceClient) {
	t.Helper()
	got, err := client.GetWelcomes(ctx, &roomsv1.GetWelcomesRequest{})
	if err != nil {
		t.Fatal(err)
	}
	req := &roomsv1.AckWelcomesRequest{}
	for _, w := range got.GetWelcomes() {
		req.JoinedIds = append(req.JoinedIds, w.GetId())
	}
	if _, err := client.AckWelcomes(ctx, req); err != nil {
		t.Fatal(err)
	}
}
