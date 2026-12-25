//go:build load

package delivery_test

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"math/rand/v2"
	"net"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connecthttp"
	"golang.org/x/crypto/argon2"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	mediav1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1/mediav1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const (
	loadRoomSize     = 5
	loadSetupWorkers = 16
	loadCallTimeout  = 30 * time.Second
	loadReadyTimeout = 3 * time.Minute
	loadGrace        = 8 * time.Second
	loadRampStep     = 10 * time.Millisecond
	loadMaxBackoff   = time.Minute
	loadRoomEpoch    = 1
	loadLinkWait     = 35 * time.Second
	loadTrailerFixed = 1 + 8 + 8
)

type loadConfig struct {
	url          string
	metricsURL   string
	restart      string
	out          string
	steps        []int
	window       time.Duration
	sendEvery    time.Duration
	mediaShare   float64
	mediaBytes   int
	messageBytes int
	cgroups      map[string]string
}

type loadEvent struct {
	at    time.Time
	kind  string
	value float64
}

type loadRun struct {
	t   *testing.T
	cfg loadConfig
	ctx context.Context //nolint:containedctx // the run is its own lifetime

	mu     sync.Mutex
	events []loadEvent

	rx, tx             atomic.Int64
	mediaUp, mediaDown atomic.Int64

	devices []*loadDevice
}

type loadNotice struct {
	group []byte
	seq   uint64
	pass  bool
}

type loadDevice struct {
	index   uint64
	actor   testkit.Actor
	address string
	token   atomic.Pointer[string]

	http     *http.Client
	accounts identityv1connect.AccountServiceClient
	sessions identityv1connect.SessionServiceClient
	rooms    roomsv1connect.RoomServiceClient
	delivery deliveryv1connect.DeliveryServiceClient
	media    mediav1connect.MediaServiceClient

	room []byte
	own  []byte
	// The server caches an unlinked answer for 30 s, so an upload right after the join is refused.
	uploadsFrom time.Time

	cursors map[string]uint64
	notices chan loadNotice

	online   atomic.Bool
	syncedAt atomic.Int64
}

type countingConn struct {
	net.Conn

	rx, tx *atomic.Int64
}

func (c countingConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p)
	c.rx.Add(int64(n))
	return n, err //nolint:wrapcheck // net.Conn passes io.EOF through as is
}

func (c countingConn) Write(p []byte) (int, error) {
	n, err := c.Conn.Write(p)
	c.tx.Add(int64(n))
	return n, err //nolint:wrapcheck // net.Conn passes its errors through as is
}

func loadEnv(name, def string) string {
	if v := os.Getenv(name); v != "" {
		return v
	}
	return def
}

func loadParse[T any](t *testing.T, name, def string, parse func(string) (T, error)) T {
	t.Helper()
	v, err := parse(loadEnv(name, def))
	if err != nil {
		t.Fatalf("%s: %v", name, err)
	}
	return v
}

func loadSettings(t *testing.T) loadConfig {
	t.Helper()
	cfg := loadConfig{
		url:          strings.TrimRight(os.Getenv("FRESENCE_LOAD_URL"), "/"),
		metricsURL:   strings.TrimRight(os.Getenv("FRESENCE_LOAD_METRICS_URL"), "/"),
		restart:      os.Getenv("FRESENCE_LOAD_RESTART"),
		out:          os.Getenv("FRESENCE_LOAD_OUT"),
		window:       loadParse(t, "FRESENCE_LOAD_WINDOW", "60s", time.ParseDuration),
		sendEvery:    loadParse(t, "FRESENCE_LOAD_SEND", "30s", time.ParseDuration),
		mediaShare:   loadParse(t, "FRESENCE_LOAD_MEDIA_SHARE", "0.05", func(s string) (float64, error) { return strconv.ParseFloat(s, 64) }),
		mediaBytes:   loadParse(t, "FRESENCE_LOAD_MEDIA_BYTES", "204800", strconv.Atoi),
		messageBytes: loadParse(t, "FRESENCE_LOAD_MESSAGE_BYTES", "2048", strconv.Atoi),
		cgroups:      map[string]string{},
	}
	for entry := range strings.SplitSeq(loadEnv("FRESENCE_LOAD_STEPS", "5,100,500,1000"), ",") {
		n, err := strconv.Atoi(strings.TrimSpace(entry))
		if err != nil || n%loadRoomSize != 0 {
			t.Fatalf("FRESENCE_LOAD_STEPS: %q is not a multiple of %d", entry, loadRoomSize)
		}
		cfg.steps = append(cfg.steps, n)
	}
	for entry := range strings.SplitSeq(os.Getenv("FRESENCE_LOAD_CGROUPS"), ",") {
		if name, path, ok := strings.Cut(entry, "="); ok {
			cfg.cgroups[name] = path
		}
	}
	return cfg
}

func (r *loadRun) record(at time.Time, kind string, value float64) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.events = append(r.events, loadEvent{at: at, kind: kind, value: value})
}

func (r *loadRun) fail(at time.Time, procedure string, err error) {
	if r.ctx.Err() != nil {
		return
	}
	code := connect.CodeOf(err)
	if code == connect.CodeResourceExhausted {
		r.record(at, "limited:"+procedure+" "+err.Error(), 1)
		return
	}
	r.record(at, "error:"+procedure+" "+code.String(), 1)
}

func (r *loadRun) newDevice(index int, nonce uint64) *loadDevice {
	d := &loadDevice{
		index:   uint64(index), //nolint:gosec // an index of a slice
		actor:   testkit.NewActor(r.t, fmt.Sprintf("load-%x-%d", nonce, index)),
		address: fmt.Sprintf("10.%d.%d.%d", index>>16&255, index>>8&255, index&255),
		cursors: map[string]uint64{},
		notices: make(chan loadNotice, 256),
	}
	protocols := new(http.Protocols)
	protocols.SetUnencryptedHTTP2(true)
	d.http = &http.Client{Transport: &http.Transport{
		Protocols: protocols,
		DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			conn, err := (&net.Dialer{Timeout: 10 * time.Second}).DialContext(ctx, network, addr)
			if err != nil {
				return nil, fmt.Errorf("dial: %w", err)
			}
			return countingConn{Conn: conn, rx: &r.rx, tx: &r.tx}, nil
		},
	}}
	client := connect.NewClient(connecthttp.NewTransport(d.http, r.cfg.url, connecthttp.WithGRPC()))
	d.accounts = identityv1connect.NewAccountServiceClient(client)
	d.sessions = identityv1connect.NewSessionServiceClient(client)
	d.rooms = roomsv1connect.NewRoomServiceClient(client)
	d.delivery = deliveryv1connect.NewDeliveryServiceClient(client)
	d.media = mediav1connect.NewMediaServiceClient(client)
	return d
}

func (d *loadDevice) headers(h interface{ Set(key, value string) }) {
	h.Set("X-Forwarded-For", d.address)
	if token := d.token.Load(); token != nil {
		h.Set("Authorization", "Bearer "+*token)
	}
}

func (d *loadDevice) context(ctx context.Context) context.Context {
	ctx, info := connect.NewClientContext(ctx)
	d.headers(info.RequestHeader())
	return ctx
}

func loadCall[Req, Res any](r *loadRun, d *loadDevice, procedure string, rpc func(context.Context, *Req) (*Res, error), req *Req) (*Res, error) {
	ctx, cancel := context.WithTimeout(r.ctx, loadCallTimeout)
	defer cancel()
	start := time.Now()
	res, err := rpc(d.context(ctx), req)
	if err != nil {
		r.fail(start, procedure, err)
		return nil, fmt.Errorf("%s: %w", procedure, err)
	}
	r.record(start, "rpc:"+procedure, float64(time.Since(start).Microseconds())/1000)
	return res, nil
}

func loadSolve(ch *identityv1.GetRegistrationChallengeResponse, genesis []byte) []byte {
	registration := protocolSum("fresence/registration/v1", genesis)
	for i := uint64(0); ; i++ {
		nonce := binary.BigEndian.AppendUint64(nil, i)
		password := bytes.Join([][]byte{ch.GetChallenge(), registration, nonce}, nil)
		sum := argon2.IDKey(password, ch.GetChallenge(), ch.GetIterations(), ch.GetMemoryKib(), uint8(ch.GetParallelism()), 32) //nolint:gosec // a small server setting
		if leadingZeros(sum) >= int(ch.GetDifficultyBits()) {
			return nonce
		}
	}
}

func (r *loadRun) signIn(d *loadDevice) error {
	nonce, err := loadCall(r, d, "Challenge", d.sessions.Challenge, &identityv1.ChallengeRequest{})
	if err != nil {
		return err
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: d.actor.Device(), Nonce: nonce.GetNonce(), ServerOrigin: r.cfg.url, AccountId: d.actor.Account,
	})
	if err != nil {
		return fmt.Errorf("auth proof: %w", err)
	}
	res, err := loadCall(r, d, "SignIn", d.sessions.SignIn, &identityv1.SignInRequest{
		DeviceId: d.actor.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, d.actor.Key, proof),
	})
	if err != nil {
		return err
	}
	token := res.GetToken()
	d.token.Store(&token)
	return nil
}

func (r *loadRun) register(d *loadDevice) error {
	challenge, err := loadCall(r, d, "GetRegistrationChallenge", d.accounts.GetRegistrationChallenge, &identityv1.GetRegistrationChallengeRequest{})
	if err != nil {
		return err
	}
	genesis := d.actor.Genesis()
	_, err = loadCall(r, d, "CreateAccount", d.accounts.CreateAccount, &identityv1.CreateAccountRequest{
		Genesis: genesis,
		Proof: &identityv1.CreateAccountRequest_Pow{Pow: &identityv1.PowProof{
			Challenge: challenge.GetChallenge(), Nonce: loadSolve(challenge, genesis.GetLink()),
		}},
	})
	if err != nil {
		return err
	}
	if err := r.signIn(d); err != nil {
		return err
	}
	d.own = protocolSum("fresence/account-group", d.actor.Account)
	_, err = loadCall(r, d, "CreateGroup", d.rooms.CreateGroup, &roomsv1.CreateGroupRequest{GroupId: d.own})
	return err
}

// setupRoom registers the members and puts them into one room with a single commit of the first.
func (r *loadRun) setupRoom(members []*loadDevice) error {
	for _, d := range members {
		if err := r.register(d); err != nil {
			return err
		}
	}
	owner := members[0]
	group := protocolSum("load/room", owner.actor.Account)
	if _, err := loadCall(r, owner, "CreateGroup", owner.rooms.CreateGroup, &roomsv1.CreateGroupRequest{GroupId: group}); err != nil {
		return err
	}
	commit := &roomsv1.SendCommitRequest{
		GroupId: group, Commit: testkit.MLSMessage(group, 0, testkit.ContentCommit), Meta: &roomsv1.Meta{},
	}
	for _, d := range members[1:] {
		ref := &roomsv1.DeviceRef{AccountId: d.actor.Account, DeviceId: d.actor.Device()}
		commit.Meta.Added = append(commit.Meta.Added, ref)
		commit.Welcomes = append(commit.Welcomes, &roomsv1.WelcomeSend{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")})
	}
	if _, err := loadCall(r, owner, "SendCommit", owner.rooms.SendCommit, commit); err != nil {
		return err
	}
	for _, d := range members {
		d.room = group
		d.uploadsFrom = time.Now().Add(loadLinkWait)
		if d == owner {
			continue
		}
		if err := r.acceptWelcomes(d); err != nil {
			return err
		}
	}
	return nil
}

func (r *loadRun) acceptWelcomes(d *loadDevice) error {
	got, err := loadCall(r, d, "GetWelcomes", d.rooms.GetWelcomes, &roomsv1.GetWelcomesRequest{})
	if err != nil || len(got.GetWelcomes()) == 0 {
		return err
	}
	ack := &roomsv1.AckWelcomesRequest{}
	for _, w := range got.GetWelcomes() {
		ack.JoinedIds = append(ack.JoinedIds, w.GetId())
	}
	_, err = loadCall(r, d, "AckWelcomes", d.rooms.AckWelcomes, ack)
	return err
}

func (r *loadRun) grow(n int, nonce uint64) {
	from := len(r.devices)
	for i := from; i < n; i++ {
		r.devices = append(r.devices, r.newDevice(i, nonce))
	}
	rooms := make(chan []*loadDevice)
	var wg sync.WaitGroup
	var failed atomic.Pointer[error]
	for range loadSetupWorkers {
		wg.Go(func() {
			for members := range rooms {
				if err := r.setupRoom(members); err != nil {
					failed.Store(&err)
				}
			}
		})
	}
	for i := from; i < n; i += loadRoomSize {
		rooms <- r.devices[i : i+loadRoomSize]
	}
	close(rooms)
	wg.Wait()
	if err := failed.Load(); err != nil {
		r.t.Fatalf("setup up to %d devices: %v", n, *err)
	}
}

func (r *loadRun) start(d *loadDevice) {
	go r.work(d)
	go r.connect(d)
	go r.publish(d)
}

func (r *loadRun) sleep(d time.Duration) bool {
	select {
	case <-r.ctx.Done():
		return false
	case <-time.After(d):
		return true
	}
}

// connect keeps the device's stream up with the client's backoff.
func (r *loadRun) connect(d *loadDevice) {
	backoff := time.Second
	for r.ctx.Err() == nil {
		if r.listen(d) {
			backoff = time.Second
		}
		d.online.Store(false)
		if !r.sleep(time.Duration(float64(backoff) * (0.5 + rand.Float64()/2))) { //nolint:gosec // jitter
			return
		}
		backoff = min(backoff*2, loadMaxBackoff)
	}
}

// listen reads one stream until it ends and reports whether it ever opened.
func (r *loadRun) listen(d *loadDevice) bool {
	ctx, cancel := context.WithCancel(r.ctx)
	defer cancel()
	start := time.Now()
	stream, err := d.delivery.Subscribe(d.context(ctx), &deliveryv1.SubscribeRequest{Present: true})
	if err != nil {
		r.fail(start, "Subscribe", err)
		return false
	}
	opened := false
	for {
		message, err := stream.Receive()
		if err != nil {
			r.fail(time.Now(), "Subscribe", err)
			if connect.CodeOf(err) == connect.CodeUnauthenticated {
				_ = r.signIn(d)
			}
			return opened
		}
		if !opened {
			opened = true
			d.online.Store(true)
			d.notices <- loadNotice{pass: true}
		}
		if item := message.GetGroupLog(); item != nil {
			d.notices <- loadNotice{group: item.GetGroupId(), seq: item.GetSeq()}
		}
		if message.GetHeartbeat() != nil {
			go func() {
				_, _ = loadCall(r, d, "SetPresence", d.delivery.SetPresence, &deliveryv1.SetPresenceRequest{Present: true})
			}()
		}
	}
}

func (r *loadRun) work(d *loadDevice) {
	for {
		select {
		case <-r.ctx.Done():
			return
		case n := <-d.notices:
			switch {
			case n.pass:
				r.pass(d)
			case n.seq == 0 || n.seq > d.cursors[string(n.group)]:
				r.fetch(d, n.group)
			}
		}
	}
}

// pass is what the client's rooms.refresh asks the server after every reconnect.
func (r *loadRun) pass(d *loadDevice) {
	started := time.Now()
	ok := r.fetch(d, d.own) && r.fetch(d, d.room)
	ok = r.acceptWelcomes(d) == nil && ok
	_, err := loadCall(r, d, "ListJoinRequests", d.rooms.ListJoinRequests, &roomsv1.ListJoinRequestsRequest{})
	if ok && err == nil {
		d.syncedAt.Store(time.Now().UnixNano())
		r.record(started, "pass", float64(time.Since(started).Milliseconds()))
	}
}

func (r *loadRun) fetch(d *loadDevice, group []byte) bool {
	for {
		cursor := d.cursors[string(group)]
		page, err := loadCall(r, d, "GetLog", d.rooms.GetLog, &roomsv1.GetLogRequest{GroupId: group, AfterSeq: cursor})
		if err != nil {
			return false
		}
		for _, entry := range page.GetEntries() {
			cursor = entry.GetSeq()
			r.read(d, entry)
		}
		d.cursors[string(group)] = cursor
		if len(page.GetEntries()) == 0 || cursor >= page.GetHeadSeq() {
			return true
		}
	}
}

func (r *loadRun) read(d *loadDevice, entry *roomsv1.LogEntry) {
	message := entry.GetMessage()
	if len(message) < r.cfg.messageBytes {
		return
	}
	sent := time.Unix(0, int64(binary.BigEndian.Uint64(message[len(message)-8:]))) //nolint:gosec // a timestamp this run wrote
	if binary.BigEndian.Uint64(message[len(message)-16:]) == d.index {
		return
	}
	r.record(sent, "got", float64(time.Since(sent).Microseconds())/1000)
	if n := int(message[len(message)-loadTrailerFixed]); n > 0 {
		end := len(message) - loadTrailerFixed
		go r.download(d, bytes.Clone(message[end-n:end]))
	}
}

func (r *loadRun) publish(d *loadDevice) {
	if !r.sleep(rand.N(r.cfg.sendEvery)) { //nolint:gosec // a phase
		return
	}
	slot := protocolSum("load/slot", d.actor.Device())[:16]
	ticker := time.NewTicker(r.cfg.sendEvery)
	defer ticker.Stop()
	for {
		r.send(d, slot)
		select {
		case <-r.ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

func (r *loadRun) send(d *loadDevice, slot []byte) {
	var media []byte
	if time.Now().After(d.uploadsFrom) && rand.Float64() < r.cfg.mediaShare { //nolint:gosec // a share
		media = r.upload(d)
	}
	message := testkit.MLSMessage(d.room, loadRoomEpoch, testkit.ContentApplication)
	for len(message) < r.cfg.messageBytes {
		message = binary.BigEndian.AppendUint64(message, rand.Uint64()) //nolint:gosec // incompressible padding
	}
	start := time.Now()
	message = append(message, media...)
	message = append(message, byte(len(media))) //nolint:gosec // a media id is short
	message = binary.BigEndian.AppendUint64(message, d.index)
	message = binary.BigEndian.AppendUint64(message, uint64(start.UnixNano())) //nolint:gosec // after 1970
	_, err := loadCall(r, d, "SendMessage", d.rooms.SendMessage, &roomsv1.SendMessageRequest{
		GroupId: d.room, Epoch: loadRoomEpoch, Message: message, Slot: slot,
	})
	if err == nil {
		r.record(start, "sent", 1)
	}
}

func (r *loadRun) raw(d *loadDevice, name, method, url string, body []byte, header map[string]string, want int) (*http.Response, []byte, bool) {
	ctx, cancel := context.WithTimeout(r.ctx, loadCallTimeout)
	defer cancel()
	start := time.Now()
	res, data, err := loadDo(ctx, d, method, url, body, header)
	switch {
	case err != nil:
		r.fail(start, name, err)
	case res.StatusCode == http.StatusTooManyRequests:
		r.record(start, "limited:"+name+" "+strings.TrimSpace(string(data)), 1)
	case res.StatusCode != want:
		r.record(start, "error:"+name+" "+strconv.Itoa(res.StatusCode), 1)
	default:
		r.record(start, "raw:"+name, float64(time.Since(start).Microseconds())/1000)
		return res, data, true
	}
	return nil, nil, false
}

func (r *loadRun) upload(d *loadDevice) []byte {
	content := make([]byte, r.cfg.mediaBytes)
	for i := 0; i+8 <= len(content); i += 8 {
		binary.BigEndian.PutUint64(content[i:], rand.Uint64()) //nolint:gosec // incompressible content
	}
	token := binary.BigEndian.AppendUint64(nil, rand.Uint64()) //nolint:gosec // an upload token of a test
	res, _, ok := r.raw(d, "tus_create", http.MethodPost, r.cfg.url+"/media/uploads/", nil, map[string]string{
		"Upload-Length": strconv.Itoa(len(content)),
		"Upload-Metadata": tusMetadata(map[string]string{
			"kind": "photo", "rooms": base64URL(d.room), "ttl": "3600", "token": hex.EncodeToString(token),
		}),
	}, http.StatusCreated)
	if !ok {
		return nil
	}
	_, _, ok = r.raw(d, "tus_patch", http.MethodPatch, res.Header.Get("Location"), content, map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}, http.StatusNoContent)
	if !ok {
		return nil
	}
	r.mediaUp.Add(int64(len(content)))
	id, err := hexBytes(res.Header.Get("Media-Id"))
	if err != nil {
		r.record(time.Now(), "error:tus_create media id", 1)
	}
	return id
}

func (r *loadRun) download(d *loadDevice, id []byte) {
	got, err := loadCall(r, d, "GetMedia", d.media.GetMedia, &mediav1.GetMediaRequest{MediaId: id})
	if err != nil {
		return
	}
	url := got.GetUrl()
	if strings.HasPrefix(url, "/") {
		url = r.cfg.url + url
	}
	if _, data, ok := r.raw(d, "media_get", http.MethodGet, url, nil, nil, http.StatusOK); ok {
		r.mediaDown.Add(int64(len(data)))
	}
}

func TestLoad(t *testing.T) { //nolint:paralleltest // it measures, so it runs alone
	cfg := loadSettings(t)
	if cfg.url == "" {
		t.Skip("FRESENCE_LOAD_URL names the server to load: tools/run/server load")
	}
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	r := &loadRun{t: t, cfg: cfg, ctx: ctx}
	nonce := uint64(time.Now().UnixNano()) //nolint:gosec // after 1970
	var reports []loadReport
	defer func() { r.write(reports) }()
	for _, n := range cfg.steps {
		from := len(r.devices)
		setup := time.Now()
		r.grow(n, nonce)
		t.Logf("%d devices registered in %s", n-from, time.Since(setup).Round(time.Second))
		connecting := time.Now()
		for _, d := range r.devices[from:] {
			r.start(d)
			time.Sleep(loadRampStep)
		}
		ready := r.waitSynced(connecting)
		t.Logf("step %d: %d of %d synced, p100 %s", n, ready.synced, n, ready.p100)
		time.Sleep(cfg.sendEvery / 3)
		reports = append(reports, r.measure(n, ready))
		if cfg.restart != "" {
			reports = append(reports, r.storm(n))
		}
		r.write(reports)
	}
}
