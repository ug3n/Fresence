package identity_test

import (
	"crypto/rand"
	"crypto/rsa"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"os"
	"strconv"
	"sync"
	"testing"
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/playintegrity"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	playPackage      = "app.fresence.test"
	playAccessToken  = "ya29.play-test-access-token"
	playDecodePath   = "/v1/" + playPackage + ":decodeIntegrityToken"
	unavailableCode  = "registration_integrity_unavailable"
	integrityNetwork = "203.0.113.1"
)

type decodedToken struct {
	request, app, device, account map[string]any
}

func millis(t time.Time) string { return strconv.FormatInt(t.UnixMilli(), 10) }

type googleStub struct {
	status int
	mutate func(*decodedToken)

	mu      sync.Mutex
	decodes int
	auth    string
	path    string
	body    string
}

func (g *googleStub) seen() (decodes int, auth, path, body string) {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.decodes, g.auth, g.path, g.body
}

func (g *googleStub) handler(clock *fakeClock) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/token", func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"access_token": playAccessToken, "token_type": "Bearer", "expires_in": 3600})
	})
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var request struct {
			Token string `json:"integrityToken"`
		}
		_ = json.Unmarshal(raw, &request)
		g.mu.Lock()
		g.decodes++
		g.auth, g.path, g.body = r.Header.Get("Authorization"), r.URL.Path, string(raw)
		status, mutate := g.status, g.mutate
		g.mu.Unlock()
		if status != 0 && status != http.StatusOK {
			http.Error(w, `{"error":{"status":"UNAVAILABLE"}}`, status)
			return
		}
		decoded := &decodedToken{
			request: map[string]any{
				"requestPackageName": playPackage,
				"requestHash":        request.Token,
				"timestampMillis":    millis(clock.Now()),
			},
			app:     map[string]any{"appRecognitionVerdict": "PLAY_RECOGNIZED", "packageName": playPackage},
			device:  map[string]any{"deviceRecognitionVerdict": []string{"MEETS_BASIC_INTEGRITY", "MEETS_DEVICE_INTEGRITY"}},
			account: map[string]any{"appLicensingVerdict": "UNLICENSED"},
		}
		if mutate != nil {
			mutate(decoded)
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"tokenPayloadExternal": map[string]any{
			"requestDetails": decoded.request, "appIntegrity": decoded.app,
			"deviceIntegrity": decoded.device, "accountDetails": decoded.account,
		}})
	})
	return mux
}

func playServiceAccount(t *testing.T) []byte {
	t.Helper()
	key, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	raw, err := json.Marshal(map[string]string{
		"type":         "service_account",
		"project_id":   "fresence-test",
		"private_key":  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
		"client_email": "integrity@fresence-test.iam.gserviceaccount.com",
	})
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

type playWorld struct {
	*world
	google *googleStub
}

func newPlayWorld(t *testing.T, opts ...playintegrity.Option) *playWorld {
	t.Helper()
	clock := &fakeClock{now: time.Now()}
	google := &googleStub{}
	srv := httptest.NewServer(google.handler(clock))
	t.Cleanup(srv.Close)
	account := playServiceAccount(t)
	opts = append([]playintegrity.Option{playintegrity.WithEndpoint(srv.URL), playintegrity.WithTokenURL(srv.URL + "/token")}, opts...)
	provide := fx.Provide(func(c platform.Clock) (identity.IntegrityVerifier, error) {
		return playintegrity.New(account, playPackage, srv.Client(), c, slog.New(slog.DiscardHandler), opts...)
	})
	return &playWorld{world: newWorldOn(t, proofDeps(t, "required"), clock, provide), google: google}
}

func (p *playWorld) register(label string) (int, string) {
	p.t.Helper()
	genesis := newGenesis(p.t, label)
	return p.post(genesis, integrityNetwork, integrityProof(hex.EncodeToString(registrationHash(genesis))))
}

func TestRealIntegrityVerifierCreatesAnAccountAndAsksGoogleForTheToken(t *testing.T) {
	t.Parallel()
	p := newPlayWorld(t)
	genesis := newGenesis(t, "play")
	token := hex.EncodeToString(registrationHash(genesis))
	id := p.created(p.post(genesis, integrityNetwork, integrityProof(token)))
	if kind := p.registeredWith(id); kind != "integrity" {
		t.Fatalf("registered_with %q, want integrity", kind)
	}
	decodes, auth, path, body := p.google.seen()
	if decodes != 1 || auth != "Bearer "+playAccessToken || path != playDecodePath {
		t.Fatalf("google saw %d decodes, auth %q, path %q", decodes, auth, path)
	}
	if want := `{"integrityToken":"` + token + `"}`; body != want {
		t.Fatalf("decode body %s, want %s", body, want)
	}
}

func TestIntegrityRefusedVerdictsAreInvalidProofs(t *testing.T) {
	t.Parallel()
	for name, tc := range map[string]func(clock *fakeClock, d *decodedToken){
		"sideloaded build": func(_ *fakeClock, d *decodedToken) {
			d.app = map[string]any{"appRecognitionVerdict": "UNRECOGNIZED_VERSION", "packageName": playPackage}
		},
		"another package": func(_ *fakeClock, d *decodedToken) {
			d.app = map[string]any{"appRecognitionVerdict": "PLAY_RECOGNIZED", "packageName": "app.other"}
		},
		"another request package": func(_ *fakeClock, d *decodedToken) { d.request["requestPackageName"] = "app.other" },
		"emulator": func(_ *fakeClock, d *decodedToken) {
			d.device = map[string]any{"deviceRecognitionVerdict": []string{"MEETS_BASIC_INTEGRITY"}}
		},
		"no device verdict": func(_ *fakeClock, d *decodedToken) { d.device = map[string]any{} },
		"token farm": func(_ *fakeClock, d *decodedToken) {
			d.device = map[string]any{
				"deviceRecognitionVerdict": []string{"MEETS_DEVICE_INTEGRITY"},
				"recentDeviceActivity":     map[string]any{"deviceActivityLevel": "LEVEL_4"},
			}
		},
		"token too old": func(c *fakeClock, d *decodedToken) {
			d.request["timestampMillis"] = millis(c.Now().Add(-3 * time.Minute))
		},
		"wrong request hash": func(_ *fakeClock, d *decodedToken) {
			d.request["requestHash"] = hex.EncodeToString(make([]byte, 32))
		},
		"no timestamp": func(_ *fakeClock, d *decodedToken) { delete(d.request, "timestampMillis") },
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			p := newPlayWorld(t)
			p.google.mutate = func(d *decodedToken) { tc(p.clock, d) }
			status, body := p.register("v")
			mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
			p.created(p.registerWithPow("after", integrityNetwork))
		})
	}
}

func TestIntegrityTokenFreshWithinTwoMinutesAndLicensingNotRequired(t *testing.T) {
	t.Parallel()
	p := newPlayWorld(t)
	p.google.mutate = func(d *decodedToken) {
		d.request["timestampMillis"] = millis(p.clock.Now().Add(-110 * time.Second))
		d.account = map[string]any{"appLicensingVerdict": "UNLICENSED"}
		d.device = map[string]any{
			"deviceRecognitionVerdict": []string{"MEETS_DEVICE_INTEGRITY"},
			"recentDeviceActivity":     map[string]any{"deviceActivityLevel": "LEVEL_3"},
		}
	}
	status, body := p.register("fresh")
	p.created(status, body)
}

func TestGoogleOutageIsUnavailableAndProofOfWorkStillPasses(t *testing.T) {
	t.Parallel()
	for _, code := range []int{http.StatusServiceUnavailable, http.StatusInternalServerError, http.StatusTooManyRequests, http.StatusForbidden} {
		t.Run(strconv.Itoa(code), func(t *testing.T) {
			t.Parallel()
			p := newPlayWorld(t)
			p.google.status = code
			status, body := p.register("down")
			mustRefuse(t, status, body, http.StatusServiceUnavailable, unavailableCode)
			if retry := retryAfter(t, body); retry != playintegrity.OutageRetry {
				t.Fatalf("retry after %s, want %s", retry, playintegrity.OutageRetry)
			}
			p.created(p.registerWithPow("fallback", integrityNetwork))
		})
	}
}

func TestGoogleRejectingTheTokenIsAnInvalidProof(t *testing.T) {
	t.Parallel()
	p := newPlayWorld(t)
	p.google.status = http.StatusBadRequest
	status, body := p.register("garbage")
	mustRefuse(t, status, body, http.StatusBadRequest, reasonInvalid)
}

func TestSpentDecodeBucketIsUnavailableWithoutCallingGoogle(t *testing.T) {
	t.Parallel()
	for name, limits := range map[string][2]int{"minute": {2, 100}, "day": {100, 2}} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			p := newPlayWorld(t, playintegrity.WithLimits(limits[0], limits[1]))
			for i := range 2 {
				status, body := p.register("ok" + strconv.Itoa(i))
				p.created(status, body)
			}
			status, body := p.register("flood")
			mustRefuse(t, status, body, http.StatusServiceUnavailable, unavailableCode)
			if retryAfter(t, body) <= 0 {
				t.Fatalf("a spent bucket gave no retry hint: %s", body)
			}
			if decodes, _, _, _ := p.google.seen(); decodes != 2 {
				t.Fatalf("google saw %d decodes, want 2", decodes)
			}
			p.created(p.registerWithPow("fallback", integrityNetwork))
		})
	}
}

func TestPlayIntegrityConfigIsAllOrNothing(t *testing.T) {
	t.Parallel()
	credentials := t.TempDir() + "/play.json"
	if err := os.WriteFile(credentials, playServiceAccount(t), 0o600); err != nil {
		t.Fatal(err)
	}
	for name, tc := range map[string]struct {
		path, pkg string
		start     bool
	}{
		"only credentials": {path: credentials},
		"only package":     {pkg: playPackage},
		"missing file":     {path: credentials + ".missing", pkg: playPackage},
		"both":             {path: credentials, pkg: playPackage, start: true},
		"neither":          {start: true},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			deps := proofDeps(t, "required")
			base := deps.Tune
			deps.Tune = func(c *platform.Config) {
				base(c)
				c.PlayIntegrityCredentials, c.PlayPackage = tc.path, tc.pkg
			}
			_, err := platformtest.Start(t, deps, identity.Module)
			if started := err == nil; started != tc.start {
				t.Fatalf("start error %v, want started %v", err, tc.start)
			}
		})
	}
}

func TestDecodeBucketRefillsWithTime(t *testing.T) {
	t.Parallel()
	p := newPlayWorld(t, playintegrity.WithLimits(1, 100))
	status, body := p.register("first")
	p.created(status, body)
	status, body = p.register("second")
	mustRefuse(t, status, body, http.StatusServiceUnavailable, unavailableCode)
	p.clock.Advance(time.Minute)
	status, body = p.register("third")
	p.created(status, body)
}
