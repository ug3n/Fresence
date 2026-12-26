package identity_test

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"io"
	"io/fs"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"testing"
	"testing/fstest"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/durationpb"

	protocol "github.com/ug3n/Fresence/protocol/go"
	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	roomkit "github.com/ug3n/Fresence/server/internal/testkit"
	"github.com/ug3n/Fresence/server/migrations"
)

const accountTierMigration = "00016"

type roomMember struct {
	actor roomkit.Actor
	token string
}

func (m *roomMember) ref() *roomsv1.DeviceRef {
	return &roomsv1.DeviceRef{AccountId: m.actor.Account, DeviceId: m.actor.Device()}
}

type group struct {
	id    []byte
	epoch uint64
}

type linkWorld struct {
	*world
	rooms    roomsv1connect.RoomServiceClient
	pool     *pgxpool.Pool
	tier     platform.AccountTier
	registry *prometheus.Registry
	groups   int
}

func newLinkWorld(t *testing.T) *linkWorld {
	t.Helper()
	return newLinkWorldTuned(t, nil)
}

func newLinkWorldTuned(t *testing.T, tune func(*platform.Config), extra ...fx.Option) *linkWorld {
	t.Helper()
	deps := tuned(t, tune)
	clock := &fakeClock{now: time.Now()}
	var tier platform.AccountTier
	var registry *prometheus.Registry
	w := newWorldOn(t, deps, clock, append([]fx.Option{
		rooms.Module, fx.Provide(func(d identity.DeviceDirectory) rooms.Devices { return d }),
		fx.Provide(func(d rooms.Directory) identity.Rooms { return d }),
		fx.Populate(&tier, &registry),
	}, extra...)...)
	pool, err := pgxpool.New(t.Context(), deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	return &linkWorld{world: w, rooms: roomsv1connect.NewRoomServiceClient(w.app.Client), pool: pool, tier: tier, registry: registry}
}

func (w *linkWorld) register(label string) *roomMember {
	w.t.Helper()
	actor := roomkit.NewActor(w.t, label)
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
	return &roomMember{actor: actor, token: res.GetToken()}
}

func (w *linkWorld) newRoom(m *roomMember) *group {
	w.t.Helper()
	w.groups++
	id := make([]byte, 32)
	copy(id, "linked-"+strconv.Itoa(w.groups))
	if _, err := w.rooms.CreateGroup(w.as(m.token), &roomsv1.CreateGroupRequest{GroupId: id}); err != nil {
		w.t.Fatal(err)
	}
	return &group{id: id}
}

func (w *linkWorld) newAccountGroup(m *roomMember) *group {
	w.t.Helper()
	id := sha256.Sum256(append([]byte("fresence/account-group"), m.actor.Account...))
	if _, err := w.rooms.CreateGroup(w.as(m.token), &roomsv1.CreateGroupRequest{GroupId: id[:]}); err != nil {
		w.t.Fatal(err)
	}
	return &group{id: id[:]}
}

func (w *linkWorld) startUpload(m *roomMember, g *group) (status int, body string) {
	w.t.Helper()
	req, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost, w.app.URL+"/media/uploads/", nil)
	if err != nil {
		w.t.Fatal(err)
	}
	var metadata []string
	for key, value := range map[string]string{"kind": "photo", "rooms": base64.RawURLEncoding.EncodeToString(g.id), "ttl": "3600"} {
		metadata = append(metadata, key+" "+base64.StdEncoding.EncodeToString([]byte(value)))
	}
	req.Header.Set("Authorization", "Bearer "+m.token)
	req.Header.Set("Tus-Resumable", "1.0.0")
	req.Header.Set("Upload-Length", "100")
	req.Header.Set("Upload-Metadata", strings.Join(metadata, ","))
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		w.t.Fatal(err)
	}
	defer res.Body.Close()
	answer, err := io.ReadAll(res.Body)
	if err != nil {
		w.t.Fatal(err)
	}
	return res.StatusCode, string(answer)
}

func (w *linkWorld) invite(g *group, inviter *roomMember) {
	w.t.Helper()
	w.groups++
	invite := make([]byte, 16)
	copy(invite, "invite-"+strconv.Itoa(w.groups))
	req := &roomsv1.RegisterInviteRequest{GroupId: g.id, InviteId: invite, Lifetime: durationpb.New(time.Hour)}
	if _, err := w.rooms.RegisterInvite(w.as(inviter.token), req); err != nil {
		w.t.Fatal(err)
	}
}

func (w *linkWorld) commit(g *group, by *roomMember, add, remove []*roomMember) {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	req := &roomsv1.SendCommitRequest{
		GroupId: g.id, Epoch: g.epoch, Commit: roomkit.MLSMessage(g.id, g.epoch, roomkit.ContentCommit), Meta: &roomsv1.Meta{},
	}
	for _, a := range add {
		req.Meta.Added = append(req.Meta.Added, a.ref())
		req.Welcomes = append(req.Welcomes, &roomsv1.WelcomeSend{To: a.ref(), KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")})
	}
	for _, r := range remove {
		req.Meta.Removed = append(req.Meta.Removed, r.ref())
	}
	if _, err := w.rooms.SendCommit(w.as(by.token), req); err != nil {
		w.t.Fatal(err)
	}
	for _, a := range add {
		ackJoined(w.as(a.token), w.t, w.rooms)
	}
	g.epoch++
}

func (w *linkWorld) join(g *group, inviter, joiner *roomMember) {
	w.t.Helper()
	w.commit(g, inviter, []*roomMember{joiner}, nil)
}

func (w *linkWorld) leave(g *group, m *roomMember) {
	w.t.Helper()
	w.commit(g, m, nil, []*roomMember{m})
}

func (w *linkWorld) kick(g *group, by, subject *roomMember) {
	w.t.Helper()
	w.commit(g, by, nil, []*roomMember{subject})
}

func (w *linkWorld) linkedAt(m *roomMember) (at time.Time, linked bool) {
	w.t.Helper()
	var ts *time.Time
	if err := w.pool.QueryRow(w.t.Context(), "SELECT linked_at FROM identity.accounts WHERE id = $1", m.actor.Account).Scan(&ts); err != nil {
		w.t.Fatal(err)
	}
	if ts == nil {
		return time.Time{}, false
	}
	return *ts, true
}

func (w *linkWorld) waitLinked(ms ...*roomMember) {
	w.t.Helper()
	platformtest.Eventually(w.t, "accounts linked", func() bool {
		for _, m := range ms {
			if _, ok := w.linkedAt(m); !ok {
				return false
			}
		}
		return true
	})
}

// settle returns once the identity subscriber has handled every membership event published so far: it links
// a fresh pair and waits for it, and the subscriber is one durable consumer that works in order.
func (w *linkWorld) settle(label string) {
	w.t.Helper()
	first, second := w.register(label+"-first"), w.register(label+"-second")
	w.join(w.newRoom(first), first, second)
	w.waitLinked(first, second)
}

func TestAnAccountLinksWhenAnInviteIsAccepted(t *testing.T) {
	t.Parallel()
	w := newLinkWorld(t)
	inviter, joiner := w.register("inviter"), w.register("joiner")
	log := w.newRoom(inviter)
	if _, linked := w.linkedAt(inviter); linked {
		t.Fatal("the creator of a room nobody joined must be unlinked")
	}

	w.join(log, inviter, joiner)

	w.waitLinked(inviter, joiner)
}

func TestLeavingOrBeingKickedAfterLinkingKeepsTheAccountLinked(t *testing.T) {
	t.Parallel()
	w := newLinkWorld(t)
	admin, leaver, kicked := w.register("admin"), w.register("leaver"), w.register("kicked")
	log := w.newRoom(admin)
	w.join(log, admin, leaver)
	w.join(log, admin, kicked)
	w.waitLinked(admin, leaver, kicked)
	before := map[*roomMember]time.Time{}
	for _, m := range []*roomMember{admin, leaver, kicked} {
		before[m], _ = w.linkedAt(m)
	}

	w.leave(log, leaver)
	w.kick(log, admin, kicked)
	w.settle("after-departures")

	for m, at := range before {
		if got, linked := w.linkedAt(m); !linked || !got.Equal(at) {
			t.Fatalf("account %x: linked_at %v (linked %v), want it kept at %v", m.actor.Account[:4], got, linked, at)
		}
	}
}

func TestAccountsWithOnlySoloRoomsStayUnlinked(t *testing.T) {
	t.Parallel()
	w := newLinkWorld(t)
	solo := w.register("solo")
	invitedNobody := w.newRoom(solo)
	for range 2 {
		w.newRoom(solo)
	}
	w.invite(invitedNobody, solo)

	w.settle("beside-solo")

	if _, linked := w.linkedAt(solo); linked {
		t.Fatal("three solo rooms and an unaccepted invite must leave the account unlinked")
	}
}

func TestLinkedAtKeepsItsFirstValueWhenTheAccountJoinsAnotherRoom(t *testing.T) {
	t.Parallel()
	w := newLinkWorld(t)
	host, first, second := w.register("host"), w.register("first"), w.register("second")
	w.join(w.newRoom(host), host, first)
	w.waitLinked(host, first)
	firstAt, _ := w.linkedAt(host)

	w.clock.Advance(time.Hour)
	w.join(w.newRoom(host), host, second)
	w.waitLinked(second)

	if got, _ := w.linkedAt(host); !got.Equal(firstAt) {
		t.Fatalf("linked_at of the host moved from %v to %v on a second shared room", firstAt, got)
	}
	if secondAt, _ := w.linkedAt(second); !secondAt.After(firstAt) {
		t.Fatalf("linked_at of the second joiner is %v, want after %v", secondAt, firstAt)
	}
}

func TestTierFollowsLinkedAtAsSoonAsItIsWritten(t *testing.T) {
	t.Parallel()
	w := newLinkWorld(t)
	host, guest := w.register("host"), w.register("guest")
	ctx := w.t.Context()
	if got := w.tier.Of(ctx, host.actor.Account); got != platform.TierUnlinked {
		t.Fatalf("tier of a new account = %v, want unlinked", got)
	}
	if got := w.tier.Of(ctx, []byte("no such account")); got != platform.TierUnlinked {
		t.Fatalf("tier of an unknown account = %v, want unlinked", got)
	}

	w.join(w.newRoom(host), host, guest)
	w.waitLinked(host, guest)

	for _, m := range []*roomMember{host, guest} {
		if got := w.tier.Of(ctx, m.actor.Account); got != platform.TierLinked {
			t.Fatalf("tier right after linking = %v, want linked", got)
		}
	}
}

func TestAnAccountThatJustJoinedItsFirstRoomUploadsAtOnce(t *testing.T) {
	t.Parallel()
	s3, _ := platformtest.S3(t)
	w := newLinkWorldTuned(t, func(c *platform.Config) {
		c.EnforceTiers = true
		c.S3 = s3
		c.MediaURLSecret = "test-secret-test-secret"
	}, media.Module, fx.Provide(
		func(d rooms.Directory) media.Members { return d },
		func(d identity.DeviceDirectory) media.Devices { return d },
	))
	adder, joiner := w.register("adder"), w.register("joiner")
	alone := map[*roomMember]*group{adder: w.newAccountGroup(adder), joiner: w.newAccountGroup(joiner)}
	for m, g := range alone {
		if status, body := w.startUpload(m, g); status != http.StatusForbidden || !strings.Contains(body, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_UNLINKED)) {
			t.Fatalf("upload before the join: %d %s, want 403 %s", status, body, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_UNLINKED))
		}
	}
	shared := w.newRoom(adder)

	w.join(shared, adder, joiner)
	w.waitLinked(adder, joiner)

	for name, m := range map[string]*roomMember{"adder": adder, "joiner": joiner} {
		if status, body := w.startUpload(m, shared); status != http.StatusCreated {
			t.Errorf("upload of the %s right after the join: %d %s, want 201", name, status, body)
		}
	}
}

func TestAccountTierMigrationLinksOnlyAccountsThatShareARoomWithALiveMember(t *testing.T) {
	t.Parallel()
	ctx := t.Context()
	pool, err := pgxpool.New(ctx, platformtest.EmptyPostgres(t))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	migrateBelow(t, pool, accountTierMigration)
	exec := func(query string, args ...any) {
		t.Helper()
		if _, err := pool.Exec(ctx, query, args...); err != nil {
			t.Fatalf("%s: %v", query, err)
		}
	}
	for _, id := range []string{"alice", "bob", "solo", "ghost-mate", "ghost", "none"} {
		exec("INSERT INTO identity.accounts (id, created_at) VALUES ($1, now())", []byte(id))
	}
	for _, room := range []string{"shared", "alone", "with-ghost"} {
		exec("INSERT INTO rooms.rooms (id, head_seq, head_hash, invite_policy, created_at) VALUES ($1, 0, '\\x00', 0, now())", []byte(room))
	}
	for room, accounts := range map[string][]string{
		"shared": {"alice", "bob"}, "alone": {"solo"}, "with-ghost": {"ghost-mate", "ghost"},
	} {
		for _, account := range accounts {
			exec("INSERT INTO rooms.members (room_id, account_id, role, admin_since, joined_seq, chain_seq) VALUES ($1, $2, 0, 0, 0, 0)", []byte(room), []byte(account))
		}
	}
	exec("INSERT INTO rooms.gone_accounts (account_id, gone_at) VALUES ($1, now())", []byte("ghost"))

	migrateBelow(t, pool, "")

	want := map[string]bool{"alice": true, "bob": true, "solo": false, "ghost-mate": false, "none": false}
	for id, wantLinked := range want {
		var linkedAt *time.Time
		var registeredWith string
		if err := pool.QueryRow(ctx, "SELECT linked_at, registered_with FROM identity.accounts WHERE id = $1", []byte(id)).Scan(&linkedAt, &registeredWith); err != nil {
			t.Fatal(err)
		}
		if (linkedAt != nil) != wantLinked || registeredWith != "legacy" {
			t.Errorf("account %s: linked %v, registered_with %q, want linked %v and legacy", id, linkedAt != nil, registeredWith, wantLinked)
		}
	}
}

func TestDefaultTierLimitsLowerEveryLimitForUnlinkedAccounts(t *testing.T) {
	t.Parallel()
	linked, unlinked := platform.DefaultTierLimits.For(platform.TierLinked), platform.DefaultTierLimits.For(platform.TierUnlinked)
	if unlinked.MediaAccountQuota >= linked.MediaAccountQuota || unlinked.MaxOpenUploads >= linked.MaxOpenUploads ||
		unlinked.MaxRooms >= linked.MaxRooms || unlinked.MaxSoloLogEvents >= linked.MaxSoloLogEvents ||
		unlinked.MaxPacks >= linked.MaxPacks {
		t.Fatalf("unlinked limits %+v are not all below linked %+v", unlinked, linked)
	}
}

func migrateBelow(t *testing.T, pool *pgxpool.Pool, below string) {
	t.Helper()
	set := fstest.MapFS{}
	entries, err := fs.ReadDir(migrations.FS, ".")
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range entries {
		if below != "" && e.Name() >= below {
			continue
		}
		data, err := fs.ReadFile(migrations.FS, e.Name())
		if err != nil {
			t.Fatal(err)
		}
		set[e.Name()] = &fstest.MapFile{Data: data}
	}
	if err := platform.NewMigrator(pool, platform.Migrations{FS: set}, slog.New(slog.DiscardHandler)).Up(context.Background()); err != nil {
		t.Fatal(err)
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
