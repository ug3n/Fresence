package stats_test

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/durationpb"

	protocol "github.com/ug3n/Fresence/protocol/go"
	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/stats"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

var firstDay = time.Date(2026, time.March, 10, 12, 0, 0, 0, time.UTC)

type fakeClock struct {
	mu  sync.Mutex
	now time.Time
}

func (c *fakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *fakeClock) Set(t time.Time) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = t
}

func (c *fakeClock) Advance(d time.Duration) { c.Set(c.Now().Add(d)) }

type replica struct {
	app      *platformtest.TestApp
	rollup   stats.Rollup
	registry *prometheus.Registry
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	rooms    roomsv1connect.RoomServiceClient
	delivery deliveryv1connect.DeliveryServiceClient
}

type person struct {
	actor testkit.Actor
	token string
	head  uint64
	links [][]byte
}

type world struct {
	t      *testing.T
	deps   platformtest.Deps
	clock  *fakeClock
	groups atomic.Int32
	pool   *pgxpool.Pool
	eraser identity.AccountEraser
	opts   []fx.Option
	*replica
}

func newWorld(t *testing.T, tune ...func(*platformtest.Deps)) *world {
	t.Helper()
	return newWorldWith(t, nil, tune...)
}

func newWorldWith(t *testing.T, opts []fx.Option, tune ...func(*platformtest.Deps)) *world {
	t.Helper()
	deps := platformtest.NewDeps(t)
	s3cfg, _ := platformtest.S3(t)
	deps.Tune = func(c *platform.Config) {
		c.RegistrationLimit = 1000
		c.S3 = s3cfg
		c.MediaURLSecret = "test-secret-test-secret"
		c.StreamSeenEvery = 50 * time.Millisecond
	}
	for _, f := range tune {
		f(&deps)
	}
	pool, err := pgxpool.New(t.Context(), deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	w := &world{t: t, deps: deps, clock: &fakeClock{now: firstDay}, pool: pool, opts: opts}
	w.replica = w.start()
	return w
}

func (w *world) start() *replica {
	w.t.Helper()
	r := &replica{}
	app, err := platformtest.Start(w.t, w.deps, append([]fx.Option{
		identity.Module, rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }), delivery.Module, media.Module, stats.Module,
		fx.Provide(
			func(d identity.DeviceDirectory) delivery.Devices { return d },
			func(d rooms.Directory) delivery.Rooms { return d },
			func(d rooms.Directory) media.Members { return d },
			func(d identity.DeviceDirectory) media.Devices { return d },
			func(c identity.ChainHeads) delivery.Chains { return c },
			func(c identity.Census) stats.Accounts { return c },
			func(c rooms.Census) stats.Rooms { return c },
			func(c media.Census) stats.Media { return c },
		),
		fx.Decorate(func() platform.Clock { return w.clock }),
		fx.Populate(&r.rollup, &r.registry, &w.eraser),
	}, w.opts...)...)
	if err != nil {
		w.t.Fatal(err)
	}
	r.app = app
	r.accounts = identityv1connect.NewAccountServiceClient(app.Client)
	r.sessions = identityv1connect.NewSessionServiceClient(app.Client)
	r.rooms = roomsv1connect.NewRoomServiceClient(app.Client)
	r.delivery = deliveryv1connect.NewDeliveryServiceClient(app.Client)
	return r
}

func (w *world) as(p *person) context.Context {
	ctx, info := connect.NewClientContext(w.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+p.token)
	return ctx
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
	p.token = w.tokenOf(p.actor)
}

func (w *world) signInAs(p *person, client string) {
	w.t.Helper()
	p.token = w.tokenAs(p.actor, client)
}

func (w *world) tokenOf(device testkit.Actor) string {
	w.t.Helper()
	return w.tokenAs(device, "")
}

func (w *world) tokenAs(device testkit.Actor, client string) string {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: device.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: device.Account,
	})
	if err != nil {
		w.t.Fatal(err)
	}
	ctx, info := connect.NewClientContext(w.t.Context())
	if client != "" {
		info.RequestHeader().Set(platform.ClientHeader, client)
	}
	res, err := w.sessions.SignIn(ctx, &identityv1.SignInRequest{
		DeviceId: device.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, device.Key, proof),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	return res.GetToken()
}

func (w *world) pairDevice(p *person) {
	w.t.Helper()
	sibling := p.actor.Sibling(w.t, "sibling-"+strconv.Itoa(len(p.links))+"-of-"+string(p.actor.Account))
	link := p.actor.AddDeviceLink(w.t, sibling, p.head+1, p.links[len(p.links)-1])
	if _, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{
		AccountId: p.actor.Account, SignedLink: testkit.LinkToProto(link),
	}); err != nil {
		w.t.Fatal(err)
	}
	p.head++
	p.links = append(p.links, link.Link)
}

func (w *world) closeAccount(p *person) {
	w.t.Helper()
	link := p.actor.CloseLink(w.t, p.head+1, p.links[len(p.links)-1])
	if _, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{
		AccountId: p.actor.Account, SignedLink: testkit.LinkToProto(link),
	}); err != nil {
		w.t.Fatal(err)
	}
	p.head++
	p.links = append(p.links, link.Link)
}

type room struct {
	gid   []byte
	epoch *uint64
}

func (r room) RoomID() []byte { return r.gid }

func (w *world) newRoom(p *person) room {
	w.t.Helper()
	gid := make([]byte, 32)
	copy(gid, "room-"+strconv.Itoa(int(w.groups.Add(1))))
	if _, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: gid}); err != nil {
		w.t.Fatal(err)
	}
	return room{gid: gid, epoch: new(uint64)}
}

func (w *world) createAccountGroup(p *person) room {
	w.t.Helper()
	gid := sha256.Sum256(append([]byte("fresence/account-group"), p.actor.Account...))
	if _, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: gid[:]}); err != nil {
		w.t.Fatal(err)
	}
	return room{gid: gid[:], epoch: new(uint64)}
}

// join has inviter add joiner to the room.
func (w *world) join(r room, inviter, joiner *person) {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	invite := make([]byte, 16)
	copy(invite, "invite-"+strconv.Itoa(int(w.groups.Add(1))))
	if _, err := w.rooms.RegisterInvite(w.as(inviter), &roomsv1.RegisterInviteRequest{
		GroupId: r.gid, InviteId: invite, Lifetime: durationpb.New(time.Hour),
	}); err != nil {
		w.t.Fatal(err)
	}
	ref := &roomsv1.DeviceRef{AccountId: joiner.actor.Account, DeviceId: joiner.actor.Device()}
	_, err := w.rooms.SendCommit(w.as(inviter), &roomsv1.SendCommitRequest{
		GroupId: r.gid, Epoch: *r.epoch, Commit: testkit.MLSMessage(r.gid, *r.epoch, testkit.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{ref}},
		Welcomes: []*roomsv1.WelcomeSend{{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}},
	})
	if err != nil {
		w.t.Fatal(err)
	}
	ackJoined(w.as(joiner), w.t, w.rooms)
	*r.epoch++
}

func (w *world) putCard(p *person, r room, seq uint64) error {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	_, err := w.rooms.SendMessage(w.as(p), &roomsv1.SendMessageRequest{
		GroupId: r.gid, Epoch: *r.epoch, Message: testkit.MLSMessage(r.gid, *r.epoch, testkit.ContentApplication),
	})
	_ = seq
	return err
}

func (w *world) openStream(p *person) {
	w.t.Helper()
	ctx, cancel := context.WithCancel(w.as(p))
	w.t.Cleanup(cancel)
	if _, err := w.delivery.Subscribe(ctx, &deliveryv1.SubscribeRequest{}); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) upload(p *person, room []byte, data []byte) {
	w.t.Helper()
	meta := map[string]string{"kind": "photo", "rooms": base64.RawURLEncoding.EncodeToString(room), "ttl": "3600"}
	var pairs []string
	for k, v := range meta {
		pairs = append(pairs, k+" "+base64.StdEncoding.EncodeToString([]byte(v)))
	}
	created := w.http(http.MethodPost, "/media/uploads/", p, map[string]string{
		"Upload-Length": strconv.Itoa(len(data)), "Upload-Metadata": strings.Join(pairs, ","),
	}, nil)
	if created.StatusCode != http.StatusCreated {
		w.t.Fatalf("create upload: %d", created.StatusCode)
	}
	location, err := url.Parse(created.Header.Get("Location"))
	if err != nil {
		w.t.Fatal(err)
	}
	patched := w.http(http.MethodPatch, location.EscapedPath(), p, map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}, bytes.NewReader(data))
	if patched.StatusCode != http.StatusNoContent {
		w.t.Fatalf("finish upload: %d", patched.StatusCode)
	}
}

func (w *world) http(method, target string, p *person, header map[string]string, body io.Reader) *http.Response {
	w.t.Helper()
	req, err := http.NewRequestWithContext(w.t.Context(), method, w.app.URL+target, body)
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+p.token)
	req.Header.Set("Tus-Resumable", "1.0.0")
	for k, v := range header {
		req.Header.Set(k, v)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		w.t.Fatal(err)
	}
	w.t.Cleanup(func() { res.Body.Close() })
	return res
}

func (w *world) kinds(p *person) map[string]int {
	w.t.Helper()
	rows, err := w.pool.Query(w.t.Context(), "SELECT kind, count(*) FROM stats.activity WHERE account_id = $1 GROUP BY kind", p.actor.Account)
	if err != nil {
		w.t.Fatal(err)
	}
	defer rows.Close()
	out := map[string]int{}
	for rows.Next() {
		var kind string
		var n int
		if err := rows.Scan(&kind, &n); err != nil {
			w.t.Fatal(err)
		}
		out[kind] = n
	}
	return out
}

func (w *world) awaitKinds(p *person, kinds ...string) {
	w.t.Helper()
	platformtest.Eventually(w.t, "activity "+strings.Join(kinds, ",")+" of "+hex.EncodeToString(p.actor.Account), func() bool {
		got := w.kinds(p)
		for _, k := range kinds {
			if got[k] == 0 {
				return false
			}
		}
		return true
	})
}

func (w *world) count(query string, args ...any) int {
	w.t.Helper()
	var n int
	if err := w.pool.QueryRow(w.t.Context(), query, args...).Scan(&n); err != nil {
		w.t.Fatal(err)
	}
	return n
}

func day(offset int) time.Time {
	return time.Date(firstDay.Year(), firstDay.Month(), firstDay.Day()+offset, 0, 0, 0, 0, time.UTC)
}

func (w *world) at(offset int, hour int) {
	w.clock.Set(day(offset).Add(time.Duration(hour) * time.Hour))
}

func (w *world) run() {
	w.t.Helper()
	if err := w.rollup.Run(w.t.Context()); err != nil {
		w.t.Fatal(err)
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
