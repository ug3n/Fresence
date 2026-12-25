// Package playintegrity decodes a Play Integrity standard-request token through Google and checks the verdict
// against the registration hash.
package playintegrity

import (
	"bytes"
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"

	"golang.org/x/oauth2"
	"golang.org/x/oauth2/google"
	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	defaultEndpoint = "https://playintegrity.googleapis.com"
	scope           = "https://www.googleapis.com/auth/playintegrity"
	maxResponseBody = 64 << 10
	maxLoggedError  = 200

	MaxTokenAge = 2 * time.Minute
	// OutageRetry is what the client is told to wait when Google fails; it falls back to proof of work meanwhile.
	OutageRetry = 30 * time.Second

	DecodesPerMinute = 60
	DecodesPerDay    = 5000
	secondsPerMinute = 60
	secondsPerDay    = 24 * 60 * 60
	bucketKey        = "decode"

	recognized      = "PLAY_RECOGNIZED"
	meetsDevice     = "MEETS_DEVICE_INTEGRITY"
	farmActivityTop = "LEVEL_4"
)

var errGoogleStatus = errors.New("google refused the decode call")

type Option func(*Verifier)

// WithEndpoint replaces the Play Integrity base URL.
func WithEndpoint(base string) Option {
	return func(v *Verifier) { v.endpoint = base }
}

// WithTokenURL replaces the OAuth token endpoint of the service account.
func WithTokenURL(tokenURL string) Option {
	return func(v *Verifier) { v.tokenURL = tokenURL }
}

// WithLimits replaces the global decode allowance, per minute and per day.
func WithLimits(perMinute, perDay int) Option {
	return func(v *Verifier) { v.perMinute, v.perDay = perMinute, perDay }
}

// Verifier implements the identity IntegrityVerifier. Every decode first takes a token of two global buckets
// (per minute and per day) so a flood of fake tokens cannot spend the Google quota of the project.
type Verifier struct {
	endpoint  string
	tokenURL  string
	pkg       string
	http      *http.Client
	tokens    *sharedToken
	log       *slog.Logger
	perMinute int
	perDay    int
	minute    *platform.KeyedLimiter
	day       *platform.KeyedLimiter
}

// New parses a Google service account JSON. The client carries both the OAuth token requests and the decode
// calls, so its timeout bounds each of them.
func New(credentialsJSON []byte, pkg string, client *http.Client, clock platform.Clock, log *slog.Logger, opts ...Option) (*Verifier, error) {
	jwtConfig, err := google.JWTConfigFromJSON(credentialsJSON, scope)
	if err != nil {
		return nil, fmt.Errorf("service account credentials: %w", err)
	}
	if client == nil {
		client = http.DefaultClient
	}
	v := &Verifier{
		endpoint: defaultEndpoint, pkg: pkg, http: client, log: log,
		perMinute: DecodesPerMinute, perDay: DecodesPerDay,
	}
	for _, opt := range opts {
		opt(v)
	}
	if v.tokenURL != "" {
		jwtConfig.TokenURL = v.tokenURL
	}
	v.minute = platform.NewKeyedLimiter(clock, rate.Limit(float64(v.perMinute)/secondsPerMinute), v.perMinute)
	v.day = platform.NewKeyedLimiter(clock, rate.Limit(float64(v.perDay)/secondsPerDay), v.perDay)
	// The token source keeps this context for every refresh, so it must outlive any single decode.
	source := jwtConfig.TokenSource(context.WithValue(context.Background(), oauth2.HTTPClient, client))
	v.tokens = &sharedToken{source: source, clock: clock}
	return v, nil
}

// RequestHash is the string the client puts in the Play requestHash: the lowercase hex of the registration hash.
func RequestHash(hash []byte) string { return hex.EncodeToString(hash) }

// Verify decodes token with Google and accepts it when it was made for the app, recently, for this hash, on a
// device that meets device integrity. Licensing is not required: a user may be signed out of Play.
func (v *Verifier) Verify(ctx context.Context, token, hash []byte, now time.Time) error {
	if wait := v.spendDecode(); wait > 0 {
		return application.IntegrityUnavailableError{RetryAfter: max(wait, time.Second)}
	}
	payload, err := v.decode(ctx, token)
	if err != nil {
		return err
	}
	if reason := v.refusal(payload, hash, now); reason != "" {
		v.log.InfoContext(ctx, "integrity_token_refused", "reason", reason)
		return fmt.Errorf("%w: %s", application.ErrProofInvalid, reason)
	}
	return nil
}

// spendDecode takes from the day only what the minute let through: a refused decode never reaches Google.
func (v *Verifier) spendDecode() time.Duration {
	if wait := v.minute.Take(bucketKey); wait > 0 {
		return wait
	}
	return v.day.Take(bucketKey)
}

type payload struct {
	RequestDetails struct {
		PackageName     string      `json:"requestPackageName"`
		RequestHash     string      `json:"requestHash"`
		TimestampMillis json.Number `json:"timestampMillis"`
	} `json:"requestDetails"`
	AppIntegrity struct {
		Verdict     string `json:"appRecognitionVerdict"`
		PackageName string `json:"packageName"`
	} `json:"appIntegrity"`
	DeviceIntegrity struct {
		Verdicts       []string `json:"deviceRecognitionVerdict"`
		RecentActivity struct {
			Level string `json:"deviceActivityLevel"`
		} `json:"recentDeviceActivity"`
	} `json:"deviceIntegrity"`
}

func (v *Verifier) refusal(p payload, hash []byte, now time.Time) string {
	millis, err := strconv.ParseInt(p.RequestDetails.TimestampMillis.String(), 10, 64)
	switch {
	case err != nil:
		return "no token timestamp"
	case now.Sub(time.UnixMilli(millis)).Abs() > MaxTokenAge:
		return "token too old"
	case p.RequestDetails.PackageName != v.pkg || p.AppIntegrity.PackageName != v.pkg:
		return "another package"
	case p.RequestDetails.RequestHash != RequestHash(hash):
		return "request hash differs from the registration hash"
	case p.AppIntegrity.Verdict != recognized:
		return "app not recognized: " + p.AppIntegrity.Verdict
	case !slices.Contains(p.DeviceIntegrity.Verdicts, meetsDevice):
		return "device does not meet device integrity"
	case p.DeviceIntegrity.RecentActivity.Level == farmActivityTop:
		return "too much recent device activity"
	}
	return ""
}

func (v *Verifier) decode(ctx context.Context, token []byte) (payload, error) {
	var out payload
	accessToken, err := v.tokens.Token(ctx)
	if err != nil {
		return out, v.unavailable(ctx, "access token", err)
	}
	body, err := json.Marshal(map[string]string{"integrityToken": string(token)})
	if err != nil {
		return out, fmt.Errorf("encode decode request: %w", err)
	}
	endpoint := v.endpoint + "/v1/" + url.PathEscape(v.pkg) + ":decodeIntegrityToken"
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		return out, fmt.Errorf("decode request: %w", err)
	}
	req.Header.Set("Content-Type", "application/json")
	accessToken.SetAuthHeader(req)
	resp, err := v.http.Do(req)
	if err != nil {
		return out, v.unavailable(ctx, "decode call", err)
	}
	defer func() { _ = resp.Body.Close() }()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, maxResponseBody))
	if err != nil {
		return out, v.unavailable(ctx, "decode response", err)
	}
	switch code := resp.StatusCode; {
	case code/100 == 2:
	case code == http.StatusBadRequest:
		return out, fmt.Errorf("%w: google could not decode the token", application.ErrProofInvalid)
	default:
		return out, v.unavailable(ctx, "decode call", fmt.Errorf("%w: http %d", errGoogleStatus, code))
	}
	var envelope struct {
		Payload payload `json:"tokenPayloadExternal"`
	}
	if err := json.Unmarshal(raw, &envelope); err != nil {
		return out, v.unavailable(ctx, "decode response", err)
	}
	return envelope.Payload, nil
}

func (v *Verifier) unavailable(ctx context.Context, what string, cause error) error {
	// The error of the token endpoint carries the whole body Google answered with.
	text := cause.Error()
	text = strings.ToValidUTF8(text[:min(len(text), maxLoggedError)], "")
	v.log.WarnContext(ctx, "integrity_unavailable", "step", what, "error", text)
	return application.IntegrityUnavailableError{RetryAfter: OutageRetry}
}
