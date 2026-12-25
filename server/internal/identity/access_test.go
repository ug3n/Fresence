package identity_test

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/proto"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestSignInProofForAnotherServerFails(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	_, err := w.signInWith(a, id, "https://other.example")
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	w.token(a, id)
}

func TestNonceIsSingleUse(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	nonce, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.redeem(a, id, nonce.GetNonce(), platformtest.Origin); err != nil {
		t.Fatal(err)
	}
	_, err = w.redeem(a, id, nonce.GetNonce(), platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestNonceExpiresAfterSixtySeconds(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	nonce, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		t.Fatal(err)
	}
	w.clock.Advance(61 * time.Second)
	_, err = w.redeem(a, id, nonce.GetNonce(), platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestProofIssuedByOneInstanceIsRedeemedByAnother(t *testing.T) {
	t.Parallel()
	deps := tuned(t, nil)
	clock := &fakeClock{now: time.Now()}
	first, second := newWorldOn(t, deps, clock), newWorldOn(t, deps, clock)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := first.create(c, a)
	nonce, err := first.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		t.Fatal(err)
	}
	res, err := second.redeem(a, id, nonce.GetNonce(), platformtest.Origin)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := first.probe(res.GetToken()); err != nil {
		t.Fatalf("token from one instance on the other: %v", err)
	}
	_, err = first.redeem(a, id, nonce.GetNonce(), platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestScannedDeviceSignsInWithoutItsAccountID(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	_, err := w.signInWith(b, nil, platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")

	w.mustAppend(c, a, testkit.AddDevice(b))
	res, err := w.signInWith(b, nil, platformtest.Origin)
	if err != nil {
		t.Fatalf("scanned device polling after AddDevice: %v", err)
	}
	if !bytes.Equal(res.GetAccountId(), id) {
		t.Fatalf("sign-in names account %x, want %x", res.GetAccountId(), id)
	}
	if _, err := w.probe(res.GetToken()); err != nil {
		t.Fatalf("token of a sign-in without account id: %v", err)
	}
	res, err = w.signInWith(a, id, platformtest.Origin)
	if err != nil || !bytes.Equal(res.GetAccountId(), id) {
		t.Fatalf("sign-in with the account id names account %x, error %v, want %x", res.GetAccountId(), err, id)
	}
}

func TestSignInWithoutAccountIDRefusesUnknownRevokedAndClosedAlike(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, revoked, closer := testkit.NewDevice("a"), testkit.NewDevice("revoked"), testkit.NewDevice("closer")
	c, closed := testkit.NewChain(t), testkit.NewChain(t)
	w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(revoked))
	w.mustAppend(c, a, testkit.Revoke(revoked))
	w.create(closed, closer)
	w.mustAppend(closed, closer, testkit.Close())

	_, unknown := w.signInWith(testkit.NewDevice("unknown"), nil, platformtest.Origin)
	platformtest.Expect(t, unknown, connect.CodeUnauthenticated, "")
	for name, d := range map[string]testkit.Device{"revoked device": revoked, "device of a closed account": closer} {
		_, err := w.signInWith(d, nil, platformtest.Origin)
		if err == nil || err.Error() != unknown.Error() {
			t.Fatalf("sign-in of a %s without account id: got %v, want the refusal of an unknown device %q", name, err, unknown)
		}
	}
}

func TestProofWithoutAccountIDKeepsNonceAndOriginBinding(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	w.create(testkit.NewChain(t), a)
	_, err := w.signInWith(a, nil, "https://other.example")
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	nonce, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.redeem(a, nil, nonce.GetNonce(), platformtest.Origin); err != nil {
		t.Fatal(err)
	}
	_, err = w.redeem(a, nil, nonce.GetNonce(), platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestTokenExpiresAfterADay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	token := w.token(a, id)
	w.clock.Advance(23 * time.Hour)
	if _, err := w.probe(token); err != nil {
		t.Fatalf("token inside its day: %v", err)
	}
	w.clock.Advance(2 * time.Hour)
	_, err := w.probe(token)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestStoredSessionValuesDoNotAuthenticate(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	token := w.token(a, id)
	pool, err := pgxpool.New(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	var stored []byte
	if err := pool.QueryRow(t.Context(), "SELECT token_hash FROM identity.sessions").Scan(&stored); err != nil {
		t.Fatal(err)
	}
	if bytes.Contains([]byte(token), stored) || string(stored) == token {
		t.Fatal("the token is stored as is")
	}
	for _, guess := range []string{string(stored), base64.RawURLEncoding.EncodeToString(stored)} {
		_, err := w.probe(guess)
		platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	}
}

// createOverHTTP posts a genesis as raw JSON so the test controls the peer headers.
func (w *world) createOverHTTP(device testkit.Device, forwardedFor string) (int, string) {
	w.t.Helper()
	genesis := testkit.NewChain(w.t).Sign(device, testkit.Genesis(device))
	return w.postOverHTTP("AccountService/CreateAccount", &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(genesis)}, forwardedFor)
}

func (w *world) postOverHTTP(procedure string, msg proto.Message, forwardedFor string) (int, string) {
	w.t.Helper()
	body, err := protojson.Marshal(msg)
	if err != nil {
		w.t.Fatal(err)
	}
	req, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost,
		w.app.URL+"/fresence.identity.v1."+procedure, bytes.NewReader(body))
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	if forwardedFor != "" {
		req.Header.Set("X-Forwarded-For", forwardedFor)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		w.t.Fatal(err)
	}
	defer res.Body.Close()
	out, _ := io.ReadAll(res.Body)
	return res.StatusCode, string(out)
}

func retryAfter(t *testing.T, body string) time.Duration {
	t.Helper()
	var refusal struct {
		Details []struct {
			Debug struct {
				Metadata map[string]string `json:"metadata"`
			} `json:"debug"`
		} `json:"details"`
	}
	if err := json.Unmarshal([]byte(body), &refusal); err != nil || len(refusal.Details) == 0 {
		t.Fatalf("refusal %s: %v", body, err)
	}
	ms, err := strconv.Atoi(refusal.Details[0].Debug.Metadata["retry_after_ms"])
	if err != nil {
		t.Fatalf("retry_after_ms in %s: %v", body, err)
	}
	return time.Duration(ms) * time.Millisecond
}

func limited(t *testing.T, trusted bool) platformtest.Deps {
	t.Helper()
	return tuned(t, func(c *platform.Config) {
		c.RegistrationLimit = 5
		if trusted {
			c.TrustedProxies = []netip.Prefix{netip.MustParsePrefix("127.0.0.1/32")}
		}
	})
}

func TestSixthAccountFromOneNetworkInAnHourIsRefused(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, limited(t, true), clock)
	addr := func(i int) string { return "2001:db8:1:2::" + strconv.Itoa(i+1) }
	for i := range 5 {
		if status, body := w.createOverHTTP(testkit.NewDevice("n"+strconv.Itoa(i)), addr(i)); status != http.StatusOK {
			t.Fatalf("account %d: %d %s", i, status, body)
		}
	}
	clock.Advance(20 * time.Minute)
	status, body := w.createOverHTTP(testkit.NewDevice("n6"), addr(6))
	if status != http.StatusTooManyRequests || !bytes.Contains([]byte(body), []byte("registration_rate_limited")) {
		t.Fatalf("sixth account: %d %s, want registration_rate_limited", status, body)
	}
	if retry := retryAfter(t, body); retry < 39*time.Minute || retry > 40*time.Minute {
		t.Fatalf("retry after %s, want the 40 minutes left of the first registration's hour", retry)
	}
	if status, body := w.createOverHTTP(testkit.NewDevice("other-net"), "2001:db8:1:3::1"); status != http.StatusOK {
		t.Fatalf("another /64: %d %s", status, body)
	}
	clock.Advance(61 * time.Minute)
	if status, body := w.createOverHTTP(testkit.NewDevice("later"), addr(7)); status != http.StatusOK {
		t.Fatalf("an hour later: %d %s", status, body)
	}
}

func TestRotatingIPv6SubnetsOfOneSiteHitsTheSiteLimit(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, limited(t, true), &fakeClock{now: time.Now()})
	subnet := func(i int) string { return "2001:db8:7:" + strconv.FormatInt(int64(i+1), 16) + "::1" }
	for i := range 20 {
		if status, body := w.createOverHTTP(testkit.NewDevice("s"+strconv.Itoa(i)), subnet(i)); status != http.StatusOK {
			t.Fatalf("account %d: %d %s", i, status, body)
		}
	}
	status, body := w.createOverHTTP(testkit.NewDevice("s21"), subnet(20))
	if status != http.StatusTooManyRequests || !bytes.Contains([]byte(body), []byte("registration_rate_limited")) {
		t.Fatalf("21st account from fresh /64s of one /48: %d %s, want registration_rate_limited", status, body)
	}
	if status, body := w.createOverHTTP(testkit.NewDevice("other-site"), "2001:db8:8::1"); status != http.StatusOK {
		t.Fatalf("another /48: %d %s", status, body)
	}
}

func TestTwoInstancesCountRegistrationsTogether(t *testing.T) {
	t.Parallel()
	deps := limited(t, true)
	clock := &fakeClock{now: time.Now()}
	first, second := newWorldOn(t, deps, clock), newWorldOn(t, deps, clock)
	for i := range 5 {
		w := []*world{first, second}[i%2]
		if status, body := w.createOverHTTP(testkit.NewDevice("r"+strconv.Itoa(i)), "203.0.113.9"); status != http.StatusOK {
			t.Fatalf("account %d: %d %s", i, status, body)
		}
	}
	if status, _ := second.createOverHTTP(testkit.NewDevice("r6"), "203.0.113.9"); status != http.StatusTooManyRequests {
		t.Fatalf("sixth account on the other instance: %d, want 429", status)
	}
}

func TestForgedForwardedForFromUntrustedPeerIsIgnored(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, limited(t, false), &fakeClock{now: time.Now()})
	for i := range 5 {
		if status, body := w.createOverHTTP(testkit.NewDevice("f"+strconv.Itoa(i)), "198.51.100."+strconv.Itoa(i+1)); status != http.StatusOK {
			t.Fatalf("account %d: %d %s", i, status, body)
		}
	}
	if status, _ := w.createOverHTTP(testkit.NewDevice("f6"), "198.51.100.200"); status != http.StatusTooManyRequests {
		t.Fatalf("sixth account with a fresh forged address: %d, want 429", status)
	}
}

func TestChallengeIsRateLimitedPerNetwork(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	for range 30 {
		if _, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{}); err != nil {
			t.Fatal(err)
		}
	}
	_, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "sign_in_rate_limited")
	if wait := platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]; wait != "1000" {
		t.Fatalf("retry_after_ms %q, want 1000", wait)
	}
	w.clock.Advance(time.Second)
	if _, err := w.sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{}); err != nil {
		t.Fatalf("challenge after the retry delay: %v", err)
	}
}

func TestRotatingIPv6SubnetsOfOneSiteHitTheChallengeLimit(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, limited(t, true), &fakeClock{now: time.Now()})
	challenge := func(i int) (int, string) {
		return w.postOverHTTP("SessionService/Challenge", &identityv1.ChallengeRequest{}, "2001:db8:7:"+strconv.FormatInt(int64(i+1), 16)+"::1")
	}
	for i := range 120 {
		if status, body := challenge(i); status != http.StatusOK {
			t.Fatalf("challenge %d: %d %s", i, status, body)
		}
	}
	status, body := challenge(120)
	if status != http.StatusTooManyRequests || !strings.Contains(body, "sign_in_rate_limited") {
		t.Fatalf("121st challenge from fresh /64s of one /48: %d %s, want sign_in_rate_limited", status, body)
	}
	if status, body := w.postOverHTTP("SessionService/Challenge", &identityv1.ChallengeRequest{}, "2001:db8:8::1"); status != http.StatusOK {
		t.Fatalf("another /48: %d %s", status, body)
	}
}

func TestSignInIsRateLimitedPerNetwork(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	id := w.create(testkit.NewChain(t), a)
	bad := &identityv1.SignInRequest{DeviceId: a.ID(), Proof: []byte("x"), Sig: []byte("x")}
	for range 30 {
		_, err := w.sessions.SignIn(t.Context(), bad)
		platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	}
	_, err := w.sessions.SignIn(t.Context(), bad)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "sign_in_rate_limited")
	w.clock.Advance(time.Second)
	if _, err := w.signIn(a, id); err != nil {
		t.Fatalf("sign-in after the retry delay: %v", err)
	}
}

func TestLinkPollEveryTwoSecondsIsNotLimited(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	id := w.create(testkit.NewChain(t), a)
	for range 100 {
		if _, err := w.signIn(a, id); err != nil {
			t.Fatal(err)
		}
		w.clock.Advance(2 * time.Second)
	}
}
