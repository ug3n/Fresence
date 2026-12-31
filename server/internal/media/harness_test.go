package media_test

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/hex"
	"io"
	"maps"
	"math/rand/v2"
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
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	mediav1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1/mediav1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/media"
	mediaevents "github.com/ug3n/Fresence/server/internal/media/events"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const mib = 1 << 20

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

// deletions counts the MediaDeleted events the bus delivered, by media id.
type deletions struct {
	mu sync.Mutex
	n  map[string]int
}

func (d *deletions) add(id []byte) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.n[string(id)]++
}

func (d *deletions) counts() map[string]int {
	d.mu.Lock()
	defer d.mu.Unlock()
	return maps.Clone(d.n)
}

func (d *deletions) distinct() int { return len(d.counts()) }

type person struct {
	actor testkit.Actor
	token string
}

// replica is one running app of the world.
type replica struct {
	app   *platformtest.TestApp
	media mediav1connect.MediaServiceClient
}

// heldMembers holds a membership check, which an upload's creation makes after its token was accepted.
type heldMembers struct {
	media.Members
	hold *atomic.Pointer[func()]
}

func (m heldMembers) IsMember(ctx context.Context, room, account []byte) (bool, error) {
	member, err := m.Members.IsMember(ctx, room, account)
	if hold := m.hold.Load(); hold != nil {
		(*hold)()
	}
	return member, err
}

type world struct {
	t          *testing.T
	memberHold atomic.Pointer[func()]
	deps       platformtest.Deps
	tuning     media.Tuning
	bucket     *platform.S3
	clock      *fakeClock
	janitor    media.Janitor
	census     media.Census
	deletions  *deletions
	groups     atomic.Int32
	eraser     identity.AccountEraser
	registry   *prometheus.Registry

	first    *replica
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	rooms    roomsv1connect.RoomServiceClient
}

func newWorld(t *testing.T, tune ...func(*platform.Config)) *world {
	t.Helper()
	return newTunedWorld(t, media.Tuning{}, tune...)
}

func newTunedWorld(t *testing.T, tuning media.Tuning, tune ...func(*platform.Config)) *world {
	t.Helper()
	deps := platformtest.NewDeps(t)
	s3cfg, bucket := platformtest.S3(t)
	deps.Tune = func(c *platform.Config) {
		c.RegistrationLimit = 1000
		c.S3 = s3cfg
		c.MediaURLSecret = "test-secret-test-secret"
		for _, f := range tune {
			f(c)
		}
	}
	w := &world{t: t, deps: deps, tuning: tuning, bucket: bucket, clock: &fakeClock{now: time.Now()}, deletions: &deletions{n: map[string]int{}}}
	w.first = w.start(&w.janitor, &w.eraser, &w.census, &w.registry)
	w.accounts = identityv1connect.NewAccountServiceClient(w.first.app.Client)
	w.sessions = identityv1connect.NewSessionServiceClient(w.first.app.Client)
	w.rooms = roomsv1connect.NewRoomServiceClient(w.first.app.Client)
	return w
}

// poolOf limits the Postgres pool of every replica to n connections.
func poolOf(n int) func(*platform.Config) {
	return func(c *platform.Config) {
		u, err := url.Parse(c.DSN)
		if err != nil {
			panic(err)
		}
		q := u.Query()
		q.Set("pool_max_conns", strconv.Itoa(n))
		u.RawQuery = q.Encode()
		c.DSN = u.String()
	}
}

// start adds a replica on the shared database, bus and bucket.
func (w *world) start(populate ...any) *replica {
	w.t.Helper()
	app, err := platformtest.Start(w.t, w.deps,
		identity.Module, rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }), media.Module,
		fx.Provide(func(d identity.DeviceDirectory) media.Devices { return d }),
		fx.Provide(func(d rooms.Directory) media.Members { return heldMembers{Members: d, hold: &w.memberHold} }),
		fx.Provide(func(d rooms.Directory) identity.Rooms { return d }),
		fx.Decorate(func() platform.Clock { return w.clock }), fx.Supply(&w.tuning),
		platform.ProvideSubscriber(w.countDeletions),
		fx.Populate(populate...),
	)
	if err != nil {
		w.t.Fatal(err)
	}
	return &replica{app: app, media: mediav1connect.NewMediaServiceClient(app.Client)}
}

func (w *world) countDeletions() platform.Subscription {
	return platform.Subscription{
		Name: "test_media_deleted", Subject: mediaevents.SubjectMediaDeleted,
		Handle: func(_ context.Context, payload []byte) error {
			var e mediaevents.MediaDeleted
			if err := proto.Unmarshal(payload, &e); err != nil {
				return err
			}
			w.deletions.add(e.GetMediaId())
			return nil
		},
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
	return &person{actor: actor, token: w.signIn(actor)}
}

func (w *world) signIn(a testkit.Actor) string {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: a.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: a.Account,
	})
	if err != nil {
		w.t.Fatal(err)
	}
	res, err := w.sessions.SignIn(w.t.Context(), &identityv1.SignInRequest{
		DeviceId: a.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, a.Key, proof),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	return res.GetToken()
}

func (w *world) closeAccount(p *person) {
	w.t.Helper()
	_, err := w.accounts.AppendLink(w.as(p.token), &identityv1.AppendLinkRequest{AccountId: p.actor.Account, SignedLink: testkit.LinkToProto(p.actor.CloseLink(w.t, 1, p.actor.Genesis().GetLink()))})
	if err != nil {
		w.t.Fatal(err)
	}
}

type room struct {
	gid   []byte
	epoch *uint64
}

func (r room) id() []byte { return r.gid }

// newRoom creates a room with p as its first member.
func (w *world) newRoom(p *person) room {
	w.t.Helper()
	gid := make([]byte, 32)
	copy(gid, "room-"+strconv.Itoa(int(w.groups.Add(1))))
	if _, err := w.rooms.CreateGroup(w.as(p.token), &roomsv1.CreateGroupRequest{GroupId: gid}); err != nil {
		w.t.Fatal(err)
	}
	return room{gid: gid, epoch: new(uint64)}
}

func (w *world) commit(r room, by *person, add, remove *person) {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	req := &roomsv1.SendCommitRequest{
		GroupId: r.gid, Epoch: *r.epoch, Commit: testkit.MLSMessage(r.gid, *r.epoch, testkit.ContentCommit), Meta: &roomsv1.Meta{},
	}
	if add != nil {
		ref := &roomsv1.DeviceRef{AccountId: add.actor.Account, DeviceId: add.actor.Device()}
		req.Meta.Added = []*roomsv1.DeviceRef{ref}
		req.Welcomes = []*roomsv1.WelcomeSend{{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}}
	}
	if remove != nil {
		req.Meta.Removed = []*roomsv1.DeviceRef{{AccountId: remove.actor.Account, DeviceId: remove.actor.Device()}}
	}
	if _, err := w.rooms.SendCommit(w.as(by.token), req); err != nil {
		w.t.Fatal(err)
	}
	if add != nil {
		ackJoined(w.as(add.token), w.t, w.rooms)
	}
	*r.epoch++
}

// join has inviter add joiner to the room.
func (w *world) join(r room, inviter, joiner *person) {
	w.t.Helper()
	w.commit(r, inviter, joiner, nil)
}

func (w *world) leave(r room, p *person) {
	w.t.Helper()
	w.commit(r, p, nil, p)
}

func (w *world) kick(r room, by, subject *person) {
	w.t.Helper()
	w.commit(r, by, nil, subject)
}

func payload(n int, seed uint64) []byte {
	rng := rand.New(rand.NewPCG(seed, seed))
	out := make([]byte, n)
	for i := range out {
		out[i] = byte(rng.Uint32())
	}
	return out
}

type declaration struct {
	kind  string
	rooms [][]byte
	ttl   time.Duration
	token string
	gate  map[string]string
}

func photoTo(ttl time.Duration, rooms ...room) declaration {
	d := declaration{kind: "photo", ttl: ttl}
	for _, r := range rooms {
		d.rooms = append(d.rooms, r.id())
	}
	return d
}

func (d declaration) header() string {
	var names []string
	for _, r := range d.rooms {
		names = append(names, base64.RawURLEncoding.EncodeToString(r))
	}
	pairs := map[string]string{"kind": d.kind, "rooms": strings.Join(names, ","), "ttl": strconv.Itoa(int(d.ttl / time.Second))}
	if d.token != "" {
		pairs["token"] = d.token
	}
	if d.kind == "picture" && d.ttl == 0 {
		delete(pairs, "ttl")
	}
	maps.Copy(pairs, d.gate)
	var out []string
	for k, v := range pairs {
		out = append(out, k+" "+base64.StdEncoding.EncodeToString([]byte(v)))
	}
	return strings.Join(out, ",")
}

type reply struct {
	status  int
	header  http.Header
	body    []byte
	offset  int64
	mediaID []byte
}

func (w *world) do(r *replica, method, target, token string, header map[string]string, body io.Reader) reply {
	w.t.Helper()
	req, err := http.NewRequestWithContext(w.t.Context(), method, r.app.URL+target, body)
	if err != nil {
		w.t.Fatal(err)
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	for k, v := range header {
		req.Header.Set(k, v)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		w.t.Fatal(err)
	}
	defer res.Body.Close()
	data, err := io.ReadAll(res.Body)
	if err != nil {
		w.t.Fatal(err)
	}
	out := reply{status: res.StatusCode, header: res.Header, body: data}
	out.offset, _ = strconv.ParseInt(res.Header.Get("Upload-Offset"), 10, 64)
	out.mediaID, _ = hex.DecodeString(res.Header.Get("Media-Id"))
	return out
}

var tusHeaders = map[string]string{"Tus-Resumable": "1.0.0"}

func withHeaders(extra map[string]string) map[string]string {
	out := map[string]string{}
	maps.Copy(out, tusHeaders)
	maps.Copy(out, extra)
	return out
}

// tusCreate starts an upload and returns the path of its resource in the reply's Location.
func (w *world) tusCreate(r *replica, token string, size int64, d declaration) reply {
	w.t.Helper()
	return w.do(r, http.MethodPost, "/media/uploads/", token, withHeaders(map[string]string{
		"Upload-Length": strconv.FormatInt(size, 10), "Upload-Metadata": d.header(),
	}), nil)
}

func locationPath(t *testing.T, res reply) string {
	t.Helper()
	u, err := url.Parse(res.header.Get("Location"))
	if err != nil || u.Path == "" {
		t.Fatalf("no usable Location in %d %q: %v", res.status, res.body, err)
	}
	return u.EscapedPath()
}

func (w *world) tusPatch(r *replica, token, path string, offset int64, body io.Reader) reply {
	w.t.Helper()
	return w.do(r, http.MethodPatch, path, token, withHeaders(map[string]string{
		"Upload-Offset": strconv.FormatInt(offset, 10), "Content-Type": "application/offset+octet-stream",
	}), body)
}

func (w *world) tusHead(r *replica, token, path string) reply {
	w.t.Helper()
	return w.do(r, http.MethodHead, path, token, withHeaders(nil), nil)
}

// upload sends data in one request through the first replica and returns the id of the object.
func (w *world) upload(p *person, d declaration, data []byte) []byte {
	w.t.Helper()
	created := w.tusCreate(w.first, p.token, int64(len(data)), d)
	if created.status != http.StatusCreated {
		w.t.Fatalf("create: %d %s", created.status, created.body)
	}
	done := w.tusPatch(w.first, p.token, locationPath(w.t, created), 0, bytes.NewReader(data))
	if done.status != http.StatusNoContent || len(done.mediaID) == 0 || !bytes.Equal(done.mediaID, created.mediaID) {
		w.t.Fatalf("patch: %d %s, media id %x, created with %x", done.status, done.body, done.mediaID, created.mediaID)
	}
	return done.mediaID
}

func (w *world) getMedia(r *replica, p *person, id []byte) (*mediav1.GetMediaResponse, error) {
	return r.media.GetMedia(w.as(p.token), &mediav1.GetMediaRequest{MediaId: id})
}

// fetch requests a download URL the way a client does: whatever host it names, the path and query go to
// the replica.
func (w *world) fetch(r *replica, rawURL, byteRange string) reply {
	w.t.Helper()
	u, err := url.Parse(rawURL)
	if err != nil {
		w.t.Fatal(err)
	}
	header := map[string]string{}
	if byteRange != "" {
		header["Range"] = byteRange
	}
	return w.do(r, http.MethodGet, u.RequestURI(), "", header, nil)
}

// download asks for a URL as p and fetches the whole object.
func (w *world) download(p *person, id []byte) []byte {
	w.t.Helper()
	res, err := w.getMedia(w.first, p, id)
	if err != nil {
		w.t.Fatal(err)
	}
	got := w.fetch(w.first, res.GetUrl(), "")
	if got.status != http.StatusOK {
		w.t.Fatalf("download: %d %s", got.status, got.body)
	}
	return got.body
}

func (w *world) setTTL(p *person, id []byte, ttl time.Duration) (*mediav1.SetMediaTTLResponse, error) {
	return w.first.media.SetMediaTTL(w.as(p.token), &mediav1.SetMediaTTLRequest{MediaId: id, Ttl: durationpb.New(ttl)})
}

func (w *world) deleteMedia(p *person, id []byte) error {
	_, err := w.first.media.DeleteMedia(w.as(p.token), &mediav1.DeleteMediaRequest{MediaId: id})
	return err
}

func (w *world) objectKeys() []string {
	w.t.Helper()
	return platformtest.Keys(w.t, w.bucket, "media/")
}

// leaseRows counts the upload leases a request holds and how many of them have a waiter asking for release.
func (w *world) leaseRows() (held, withWaiter int) {
	w.t.Helper()
	pool, err := pgxpool.New(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	defer pool.Close()
	err = pool.QueryRow(w.t.Context(),
		`SELECT count(*), count(*) FILTER (WHERE release_requested) FROM media.upload_locks WHERE expires_at > now()`,
	).Scan(&held, &withWaiter)
	if err != nil {
		w.t.Fatal(err)
	}
	return held, withWaiter
}

func (w *world) sweep() {
	w.t.Helper()
	if err := w.janitor.Sweep(w.t.Context()); err != nil {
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
