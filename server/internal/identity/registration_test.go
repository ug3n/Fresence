package identity_test

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"
	"golang.org/x/crypto/argon2"
	"google.golang.org/protobuf/encoding/protojson"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	registrationKey = "registration-test-key-0123456789"
	powBits         = 3
	reasonInvalid   = "registration_proof_invalid"
	reasonRequired  = "registration_proof_required"
	reasonLimited   = "registration_rate_limited"
)

func proofDeps(t *testing.T, mode string) platformtest.Deps {
	t.Helper()
	return tuned(t, func(c *platform.Config) {
		c.RegistrationLimit = 5
		c.RegistrationProof = mode
		c.RegistrationKey = registrationKey
		c.RegistrationPow = platform.RegistrationPow{Bits: powBits, MemoryKiB: 64, Iterations: 1, Parallelism: 1}
		c.TrustedProxies = []netip.Prefix{netip.MustParsePrefix("127.0.0.1/32")}
	})
}

func (w *world) challenge(addr string) *identityv1.GetRegistrationChallengeResponse {
	w.t.Helper()
	status, body := w.postOverHTTP("AccountService/GetRegistrationChallenge", &identityv1.GetRegistrationChallengeRequest{}, addr)
	if status != http.StatusOK {
		w.t.Fatalf("challenge: %d %s", status, body)
	}
	var out identityv1.GetRegistrationChallengeResponse
	if err := protojson.Unmarshal([]byte(body), &out); err != nil {
		w.t.Fatal(err)
	}
	return &out
}

func registrationHash(genesis chain.SignedLink) []byte {
	sum := sha256.Sum256(append([]byte("fresence/registration/v1"), genesis.Link...))
	return sum[:]
}

func powSum(ch *identityv1.GetRegistrationChallengeResponse, genesis chain.SignedLink, nonce []byte) []byte {
	password := bytes.Join([][]byte{ch.GetChallenge(), registrationHash(genesis), nonce}, nil)
	return argon2.IDKey(password, ch.GetChallenge(), ch.GetIterations(), ch.GetMemoryKib(), uint8(ch.GetParallelism()), 32)
}

func zeroBits(sum []byte) int {
	n := 0
	for _, b := range sum {
		if b != 0 {
			for mask := byte(0x80); b&mask == 0; mask >>= 1 {
				n++
			}
			return n
		}
		n += 8
	}
	return n
}

func findNonce(t *testing.T, accept func(nonce []byte) bool) []byte {
	t.Helper()
	for i := range uint64(1 << 16) {
		nonce := binary.BigEndian.AppendUint64(nil, i)
		if accept(nonce) {
			return nonce
		}
	}
	t.Fatal("no nonce found")
	return nil
}

func solve(t *testing.T, ch *identityv1.GetRegistrationChallengeResponse, genesis chain.SignedLink) []byte {
	t.Helper()
	return findNonce(t, func(nonce []byte) bool { return zeroBits(powSum(ch, genesis, nonce)) >= int(ch.GetDifficultyBits()) })
}

func newGenesis(t *testing.T, label string) chain.SignedLink {
	t.Helper()
	device := testkit.NewDevice(label)
	return testkit.NewChain(t).Sign(device, testkit.Genesis(device))
}

func (w *world) post(genesis chain.SignedLink, addr string, proof func(*identityv1.CreateAccountRequest)) (int, string) {
	w.t.Helper()
	req := &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(genesis)}
	if proof != nil {
		proof(req)
	}
	return w.postOverHTTP("AccountService/CreateAccount", req, addr)
}

func powProof(ch *identityv1.GetRegistrationChallengeResponse, nonce []byte) func(*identityv1.CreateAccountRequest) {
	return func(r *identityv1.CreateAccountRequest) {
		r.Proof = &identityv1.CreateAccountRequest_Pow{Pow: &identityv1.PowProof{Challenge: ch.GetChallenge(), Nonce: nonce}}
	}
}

func integrityProof(token string) func(*identityv1.CreateAccountRequest) {
	return func(r *identityv1.CreateAccountRequest) {
		r.Proof = &identityv1.CreateAccountRequest_Integrity{Integrity: &identityv1.PlayIntegrityProof{Token: []byte(token)}}
	}
}

// registerWithPow fetches a challenge for addr, solves it and creates the account of a fresh device.
func (w *world) registerWithPow(label, addr string) (int, string) {
	w.t.Helper()
	genesis := newGenesis(w.t, label)
	ch := w.challenge(addr)
	return w.post(genesis, addr, powProof(ch, solve(w.t, ch, genesis)))
}

func garbageProof(w *world, label, addr string) (int, string) {
	w.t.Helper()
	ch := w.challenge(addr)
	ch.Challenge = bytes.Repeat([]byte{7}, 32)
	return w.post(newGenesis(w.t, label), addr, powProof(ch, []byte{1}))
}

func (w *world) created(status int, body string) []byte {
	t := w.t
	t.Helper()
	if status != http.StatusOK {
		t.Fatalf("create: %d %s", status, body)
	}
	var out identityv1.CreateAccountResponse
	if err := protojson.Unmarshal([]byte(body), &out); err != nil {
		t.Fatal(err)
	}
	return out.GetAccountId()
}

func mustRefuse(t *testing.T, status int, body string, want int, reason string) {
	t.Helper()
	if status != want || !strings.Contains(body, reason) {
		t.Fatalf("got %d %s, want %d %s", status, body, want, reason)
	}
}

func (w *world) registeredWith(account []byte) string {
	w.t.Helper()
	pool, err := pgxpool.New(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	w.t.Cleanup(pool.Close)
	var kind string
	if err := pool.QueryRow(w.t.Context(), "SELECT registered_with FROM identity.accounts WHERE id = $1", account).Scan(&kind); err != nil {
		w.t.Fatal(err)
	}
	return kind
}

func TestChallengeDependsOnNetworkAndWindowOnly(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Unix(1_800_000_000, 0)}
	w := newWorldOn(t, proofDeps(t, "required"), clock)
	first := w.challenge("203.0.113.1")
	if again := w.challenge("203.0.113.1"); !bytes.Equal(first.GetChallenge(), again.GetChallenge()) {
		t.Fatal("the same network in the same window got two challenges")
	}
	if other := w.challenge("203.0.113.2"); bytes.Equal(first.GetChallenge(), other.GetChallenge()) {
		t.Fatal("two networks share a challenge")
	}
	if first.GetDifficultyBits() != powBits || first.GetMemoryKib() != 64 || first.GetIterations() != 1 || first.GetParallelism() != 1 {
		t.Fatalf("challenge cost %+v, want the configured one", first)
	}
	if left := time.UnixMilli(first.GetExpiresAtMs()).Sub(clock.Now()); left < 10*time.Minute || left > 20*time.Minute {
		t.Fatalf("challenge valid for %s, want between one and two windows", left)
	}
	clock.Advance(10 * time.Minute)
	if next := w.challenge("203.0.113.1"); bytes.Equal(first.GetChallenge(), next.GetChallenge()) {
		t.Fatal("a new window kept the challenge")
	}
}

func TestChallengeNamesTheKindsTheServerAccepts(t *testing.T) {
	t.Parallel()
	pow := []identityv1.RegistrationProofKind{identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_POW}
	both := []identityv1.RegistrationProofKind{
		identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_INTEGRITY, identityv1.RegistrationProofKind_REGISTRATION_PROOF_KIND_POW,
	}
	verifier := fx.Provide(func() identity.IntegrityVerifier { return fakeIntegrity{} })
	for name, tc := range map[string]struct {
		mode   string
		extra  []fx.Option
		accept []identityv1.RegistrationProofKind
	}{
		"off":                     {mode: "off"},
		"required without google": {mode: "required", accept: pow},
		"optional without google": {mode: "optional", accept: pow},
		"required with google":    {mode: "required", extra: []fx.Option{verifier}, accept: both},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w := newWorldOn(t, proofDeps(t, tc.mode), &fakeClock{now: time.Now()}, tc.extra...)
			got := w.challenge("203.0.113.1").GetAcceptedKinds()
			if len(got) != len(tc.accept) {
				t.Fatalf("accepted kinds %v, want %v", got, tc.accept)
			}
			for i := range got {
				if got[i] != tc.accept[i] {
					t.Fatalf("accepted kinds %v, want %v", got, tc.accept)
				}
			}
		})
	}
}

func TestProofOfWorkCreatesAnAccountThatSignsIn(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	device := testkit.NewDevice("pow")
	c := testkit.NewChain(t)
	genesis := c.Sign(device, testkit.Genesis(device))
	ch := w.challenge("203.0.113.1")
	id := w.created(w.post(genesis, "203.0.113.1", powProof(ch, solve(t, ch, genesis))))
	c.Record(genesis)
	if kind := w.registeredWith(id); kind != "pow" {
		t.Fatalf("registered_with %q, want pow", kind)
	}
	if _, err := w.signIn(device, id); err != nil {
		t.Fatalf("sign in: %v", err)
	}
}

func TestProofFromAnotherNetworkIsInvalid(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	genesis := newGenesis(t, "net")
	ch := w.challenge("203.0.113.1")
	status, body := w.post(genesis, "203.0.113.2", powProof(ch, solve(t, ch, genesis)))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestProofFromTwoWindowsAgoIsInvalidAndOneWindowAgoPasses(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Unix(1_800_000_000, 0)}
	w := newWorldOn(t, proofDeps(t, "required"), clock)
	old, previous := newGenesis(t, "old"), newGenesis(t, "previous")
	ch := w.challenge("203.0.113.1")
	oldNonce, previousNonce := solve(t, ch, old), solve(t, ch, previous)

	clock.Advance(10 * time.Minute)
	w.created(w.post(previous, "203.0.113.1", powProof(ch, previousNonce)))

	clock.Advance(10 * time.Minute)
	status, body := w.post(old, "203.0.113.1", powProof(ch, oldNonce))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestProofForAnotherGenesisIsInvalid(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	solved, sent := newGenesis(t, "solved"), newGenesis(t, "sent")
	ch := w.challenge("203.0.113.1")
	nonce := findNonce(t, func(nonce []byte) bool {
		return zeroBits(powSum(ch, solved, nonce)) >= powBits && zeroBits(powSum(ch, sent, nonce)) < powBits
	})
	status, body := w.post(sent, "203.0.113.1", powProof(ch, nonce))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestProofSolvedForAnEasierDifficultyIsInvalid(t *testing.T) {
	t.Parallel()
	deps := proofDeps(t, "required")
	harder := deps.Tune
	deps.Tune = func(c *platform.Config) {
		harder(c)
		c.RegistrationPow.Bits = 6
	}
	w := newWorldOn(t, deps, &fakeClock{now: time.Now()})
	genesis := newGenesis(t, "easy")
	ch := w.challenge("203.0.113.1")
	if ch.GetDifficultyBits() != 6 {
		t.Fatalf("difficulty %d, want 6", ch.GetDifficultyBits())
	}
	easy := findNonce(t, func(nonce []byte) bool { return zeroBits(powSum(ch, genesis, nonce)) < 6 })
	status, body := w.post(genesis, "203.0.113.1", powProof(ch, easy))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
	w.created(w.post(genesis, "203.0.113.1", powProof(ch, solve(t, ch, genesis))))
}

func TestMissingProofIsRefusedWhileRequiredAndCostsNoAllowance(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	for i := range 6 {
		status, body := w.post(newGenesis(t, "none"+strconv.Itoa(i)), "203.0.113.1", nil)
		mustRefuse(t, status, body, http.StatusBadRequest, reasonRequired)
	}
	w.created(w.registerWithPow("after", "203.0.113.1"))
}

func TestWithoutProofOptionalAndOffCreateAccountsMarkedNone(t *testing.T) {
	t.Parallel()
	for _, mode := range []string{"", "off", "optional"} {
		t.Run("mode "+mode, func(t *testing.T) {
			t.Parallel()
			w := newWorldOn(t, proofDeps(t, mode), &fakeClock{now: time.Now()})
			id := w.created(w.post(newGenesis(t, "bare"), "203.0.113.1", nil))
			if kind := w.registeredWith(id); kind != "none" {
				t.Fatalf("registered_with %q, want none", kind)
			}
		})
	}
}

func TestOptionalChecksAProofThatIsThere(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "optional"), &fakeClock{now: time.Now()})
	id := w.created(w.registerWithPow("good", "203.0.113.1"))
	if kind := w.registeredWith(id); kind != "pow" {
		t.Fatalf("registered_with %q, want pow", kind)
	}
	status, body := garbageProof(w, "bad", "203.0.113.1")
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestOffIgnoresProofs(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "off"), &fakeClock{now: time.Now()})
	id := w.created(garbageProof(w, "ignored", "203.0.113.1"))
	if kind := w.registeredWith(id); kind != "none" {
		t.Fatalf("registered_with %q, want none", kind)
	}
}

func TestSixthProofOfWorkAccountInAnHourIsRefused(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, proofDeps(t, "required"), clock)
	addr := func(i int) string { return "2001:db8:1:2::" + strconv.Itoa(i+1) }
	for i := range 5 {
		w.created(w.registerWithPow("p"+strconv.Itoa(i), addr(i)))
	}
	clock.Advance(20 * time.Minute)
	status, body := w.registerWithPow("sixth", addr(6))
	mustRefuse(t, status, body, http.StatusTooManyRequests, reasonLimited)
	if retry := retryAfter(t, body); retry < 39*time.Minute || retry > 40*time.Minute {
		t.Fatalf("retry after %s, want the 40 minutes left of the first attempt's hour", retry)
	}
	clock.Advance(41 * time.Minute)
	w.created(w.registerWithPow("later", addr(7)))
}

func TestGarbageProofsSpendTheAllowance(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	for i := range 5 {
		status, body := garbageProof(w, "g"+strconv.Itoa(i), "203.0.113.9")
		mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
	}
	status, body := w.registerWithPow("valid", "203.0.113.9")
	mustRefuse(t, status, body, http.StatusTooManyRequests, reasonLimited)
	w.created(w.registerWithPow("elsewhere", "203.0.113.10"))
}

func TestTwoReplicasCountProofAttemptsTogether(t *testing.T) {
	t.Parallel()
	deps := proofDeps(t, "required")
	clock := &fakeClock{now: time.Now()}
	replicas := []*world{newWorldOn(t, deps, clock), newWorldOn(t, deps, clock)}
	for i := range 5 {
		w := replicas[i%2]
		if i%2 == 0 {
			w.created(w.registerWithPow("r"+strconv.Itoa(i), "203.0.113.9"))
		} else {
			status, body := garbageProof(w, "r"+strconv.Itoa(i), "203.0.113.9")
			mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
		}
	}
	for _, w := range replicas {
		status, body := w.registerWithPow("over", "203.0.113.9")
		mustRefuse(t, status, body, http.StatusTooManyRequests, reasonLimited)
	}
}

func TestRotatingIPv6SubnetsOfOneSiteHitTheProofLimit(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()})
	subnet := func(i int) string { return "2001:db8:7:" + strconv.FormatInt(int64(i+1), 16) + "::1" }
	for i := range 20 {
		status, body := garbageProof(w, "s"+strconv.Itoa(i), subnet(i))
		mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
	}
	status, body := garbageProof(w, "s21", subnet(20))
	mustRefuse(t, status, body, http.StatusTooManyRequests, reasonLimited)
}

const integrityRetry = 30 * time.Second

// fakeIntegrity accepts a token that is the registration hash itself, and reports an outage for "down".
type fakeIntegrity struct{}

func (fakeIntegrity) Verify(_ context.Context, token, hash []byte, _ time.Time) error {
	switch {
	case string(token) == "down":
		return identity.IntegrityUnavailableError{RetryAfter: integrityRetry}
	case bytes.Equal(token, hash):
		return nil
	}
	return identity.ErrIntegrityInvalid
}

func integrityWorld(t *testing.T, mode string, verifier bool) *world {
	t.Helper()
	var extra []fx.Option
	if verifier {
		extra = append(extra, fx.Provide(func() identity.IntegrityVerifier { return fakeIntegrity{} }))
	}
	return newWorldOn(t, proofDeps(t, mode), &fakeClock{now: time.Now()}, extra...)
}

func TestIntegrityProofCoversTheRegistrationHash(t *testing.T) {
	t.Parallel()
	w := integrityWorld(t, "required", true)
	genesis, other := newGenesis(t, "play"), newGenesis(t, "other")
	status, body := w.post(genesis, "203.0.113.1", integrityProof(string(registrationHash(other))))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
	id := w.created(w.post(genesis, "203.0.113.1", integrityProof(string(registrationHash(genesis)))))
	if kind := w.registeredWith(id); kind != "integrity" {
		t.Fatalf("registered_with %q, want integrity", kind)
	}
}

func TestIntegrityOutageIsUnavailableAndProofOfWorkStillPasses(t *testing.T) {
	t.Parallel()
	w := integrityWorld(t, "required", true)
	status, body := w.post(newGenesis(t, "down"), "203.0.113.1", integrityProof("down"))
	mustRefuse(t, status, body, http.StatusServiceUnavailable, "registration_integrity_unavailable")
	if retry := retryAfter(t, body); retry != integrityRetry {
		t.Fatalf("retry after %s, want %s", retry, integrityRetry)
	}
	w.created(w.registerWithPow("fallback", "203.0.113.1"))
}

func TestIntegrityProofIsInvalidWithoutAVerifier(t *testing.T) {
	t.Parallel()
	w := integrityWorld(t, "required", false)
	genesis := newGenesis(t, "none")
	status, body := w.post(genesis, "203.0.113.1", integrityProof(string(registrationHash(genesis))))
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestIntegrityAttemptsAreLimitedToTenAnHour(t *testing.T) {
	t.Parallel()
	deps := proofDeps(t, "required")
	base := deps.Tune
	deps.Tune = func(c *platform.Config) {
		base(c)
		c.RegistrationIntegrityLimit = 10
	}
	w := newWorldOn(t, deps, &fakeClock{now: time.Now()}, fx.Provide(func() identity.IntegrityVerifier { return fakeIntegrity{} }))
	for i := range 10 {
		genesis := newGenesis(t, "i"+strconv.Itoa(i))
		w.created(w.post(genesis, "203.0.113.1", integrityProof(string(registrationHash(genesis)))))
	}
	genesis := newGenesis(t, "i11")
	status, body := w.post(genesis, "203.0.113.1", integrityProof(string(registrationHash(genesis))))
	mustRefuse(t, status, body, http.StatusTooManyRequests, reasonLimited)
	for i := range 5 {
		w.created(w.registerWithPow("pow"+strconv.Itoa(i), "203.0.113.1"))
	}
}

func TestRegistrationMetricCountsEveryVerdict(t *testing.T) {
	t.Parallel()
	var registry *prometheus.Registry
	w := newWorldOn(t, proofDeps(t, "required"), &fakeClock{now: time.Now()}, fx.Populate(&registry),
		fx.Provide(func() identity.IntegrityVerifier { return fakeIntegrity{} }))
	count := func(kind, result string) float64 {
		n, _ := platformtest.Sample(t, registry, "fresence_registration_total", map[string]string{"kind": kind, "result": result})
		return n
	}
	w.created(w.registerWithPow("ok", "203.0.113.1"))
	garbageProof(w, "bad", "203.0.113.1")
	w.post(newGenesis(t, "missing"), "203.0.113.1", nil)
	w.post(newGenesis(t, "down"), "203.0.113.1", integrityProof("down"))
	for i := range 3 {
		garbageProof(w, "more"+strconv.Itoa(i), "203.0.113.1")
	}
	w.registerWithPow("limited", "203.0.113.1")
	for _, want := range []struct {
		kind, result string
		n            float64
	}{
		{"pow", "ok", 1}, {"pow", "invalid", 4}, {"none", "missing", 1}, {"integrity", "unavailable", 1}, {"pow", "rate_limited", 1},
	} {
		if got := count(want.kind, want.result); got != want.n {
			t.Errorf("fresence_registration_total{kind=%s,result=%s} = %v, want %v", want.kind, want.result, got, want.n)
		}
	}
}
