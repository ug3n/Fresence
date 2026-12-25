package platform

import (
	"cmp"
	"errors"
	"fmt"
	"log/slog"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"time"
)

var (
	errNotPositive = errors.New("must be positive")
	errNotSet      = errors.New("not set")
	errNotBool     = errors.New("want true or false")
	errNotPostgres = errors.New("want a postgres:// URL")
	errNotOrigin   = errors.New("want an http:// or https:// origin")
	errPublicValue = errors.New("the value in compose.yaml is public and works only with a local http " +
		"FRESENCE_ORIGIN, set your own: openssl rand -hex 32")
)

// Must match the default in server/compose.yaml.
const publicMediaURLSecret = "fresence-dev-media-url-secret" //nolint:gosec // public on purpose, to be refused

type Config struct {
	Addr string
	// MetricsAddr serves /metrics without authentication; empty serves no metrics.
	MetricsAddr     string
	LogLevel        slog.Level
	ShutdownTimeout time.Duration
	// IdleTimeout closes a keep-alive connection with no request in flight; zero is three minutes.
	IdleTimeout time.Duration
	DSN         string
	NATSURL     string
	// UnaryTimeout is the server's deadline of a unary RPC; zero is 30 seconds. Only tests lower it.
	UnaryTimeout time.Duration
	// Origin is what clients sign into their sign-in proof, such as https://fresence.ug3n.com.
	Origin            string
	TrustedProxies    []netip.Prefix
	MinClient         map[string]Version
	RegistrationLimit int
	// RegistrationProof is off, optional or required; empty is off. A mode other than off needs RegistrationKey.
	RegistrationProof string
	// RegistrationKey keys the registration challenge; every replica shares it.
	RegistrationKey string
	// RegistrationIntegrityLimit is the integrity-proof attempts per network per hour; zero is 10.
	RegistrationIntegrityLimit int
	// PlayIntegrityCredentials is the path of a Google service account file that may decode Play Integrity tokens,
	// and PlayPackage the Android package they must be made for; either empty leaves integrity proofs off.
	PlayIntegrityCredentials string
	PlayPackage              string
	// RegistrationPow is the proof-of-work cost; a zero field is its default (4 bits, 4096 KiB, 2 passes, 1 lane).
	RegistrationPow RegistrationPow
	// DBMaxConns caps the Postgres pool of one replica; zero leaves the pgx default of max(4, NumCPU).
	DBMaxConns int
	S3         S3Config
	// MediaURLSecret signs download URLs, which are valid on every replica that shares it.
	MediaURLSecret string
	// MediaAccountQuota is the bytes an account may hold in media; zero is 100 MiB. Only scenario tests lower it.
	MediaAccountQuota int64
	// MediaTotalLimit is the bytes all accounts together may hold in media; zero is no cap.
	MediaTotalLimit int64
	// RoomLogTotalLimit is the bytes all room logs together may hold; zero is no cap.
	RoomLogTotalLimit int64
	// EnforceTiers applies the unlinked limits of DefaultTierLimits; off, every account has the linked limits.
	EnforceTiers bool
	// CommitGap is the least time between two commits of a room; zero is one second. Only scenario tests lower it.
	CommitGap time.Duration
	// GitHubURL is where releases are mirrored from; only tests override it.
	GitHubURL string
	// OTLPEndpoint is the host:port of a collector that takes spans over plain gRPC; empty exports none.
	OTLPEndpoint string
	// FCMCredentials is the path of a Google service account file for push; empty sends no pushes.
	FCMCredentials string
	// StreamSeenEvery is how often an open stream tells the call observer its account is still there; zero is a minute.
	StreamSeenEvery time.Duration
}

type RegistrationPow struct {
	Bits        uint32
	MemoryKiB   uint32
	Iterations  uint32
	Parallelism uint32
}

const (
	defaultRegistrationLimit = 5
	defaultDBMaxConns        = 24
)

func LoadConfig(getenv func(string) string) (Config, error) {
	cfg := Config{
		Addr:              cmp.Or(getenv("FRESENCE_ADDR"), ":8080"),
		MetricsAddr:       getenv("FRESENCE_METRICS_ADDR"),
		ShutdownTimeout:   10 * time.Second,
		DSN:               getenv("FRESENCE_DSN"),
		NATSURL:           cmp.Or(getenv("FRESENCE_NATS_URL"), "nats://127.0.0.1:4222"),
		Origin:            getenv("FRESENCE_ORIGIN"),
		RegistrationLimit: defaultRegistrationLimit,
		DBMaxConns:        defaultDBMaxConns,
		MediaURLSecret:    getenv("FRESENCE_MEDIA_URL_SECRET"),
		GitHubURL:         cmp.Or(getenv("FRESENCE_GITHUB_URL"), "https://github.com"),
		OTLPEndpoint:      getenv("FRESENCE_OTLP_ENDPOINT"),
		FCMCredentials:    getenv("FRESENCE_FCM_CREDENTIALS"),
	}
	cfg, err := withAccess(cfg, getenv)
	if err != nil {
		return cfg, err
	}
	cfg, err = withS3(cfg, getenv)
	if err != nil {
		return cfg, err
	}
	cfg, err = withCommitGap(cfg, getenv)
	if err != nil {
		return cfg, err
	}
	if err := cfg.LogLevel.UnmarshalText([]byte(cmp.Or(getenv("FRESENCE_LOG_LEVEL"), "info"))); err != nil {
		return cfg, fmt.Errorf("FRESENCE_LOG_LEVEL: %w", err)
	}
	if v := getenv("FRESENCE_SHUTDOWN_TIMEOUT"); v != "" {
		d, err := time.ParseDuration(v)
		if err != nil {
			return cfg, fmt.Errorf("FRESENCE_SHUTDOWN_TIMEOUT: %w", err)
		}
		if d <= 0 {
			return cfg, fmt.Errorf("FRESENCE_SHUTDOWN_TIMEOUT: %w, got %s", errNotPositive, v)
		}
		cfg.ShutdownTimeout = d
	}
	if v := getenv("FRESENCE_DB_MAX_CONNS"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n <= 0 {
			return cfg, fmt.Errorf("FRESENCE_DB_MAX_CONNS: %w, got %s", errNotPositive, v)
		}
		cfg.DBMaxConns = n
	}
	return cfg, cfg.validate()
}

func (c Config) validate() error {
	if c.MediaURLSecret == publicMediaURLSecret && c.Origin != "" && !localOrigin(c.Origin) {
		return fmt.Errorf("FRESENCE_MEDIA_URL_SECRET: %w", errPublicValue)
	}
	if c.DSN == "" {
		return nil
	}
	return c.validDSN()
}

func localOrigin(origin string) bool {
	u, err := url.Parse(origin)
	if err != nil || u.Scheme != "http" {
		return false
	}
	addr, err := netip.ParseAddr(u.Hostname())
	return u.Hostname() == "localhost" || (err == nil && (addr.IsLoopback() || addr.IsPrivate()))
}

func withMediaQuota(c Config, getenv func(string) string) (Config, error) {
	for _, limit := range []struct {
		key  string
		into *int64
	}{
		{"FRESENCE_MEDIA_ACCOUNT_QUOTA", &c.MediaAccountQuota},
		{"FRESENCE_MEDIA_TOTAL_LIMIT", &c.MediaTotalLimit},
		{"FRESENCE_ROOM_LOG_TOTAL_LIMIT", &c.RoomLogTotalLimit},
	} {
		v := getenv(limit.key)
		if v == "" {
			continue
		}
		n, err := strconv.ParseInt(v, 10, 64)
		if err != nil || n <= 0 {
			return c, fmt.Errorf("%s: %w, got %s", limit.key, errNotPositive, v)
		}
		*limit.into = n
	}
	return c, nil
}

func withEnforceTiers(c Config, getenv func(string) string) (Config, error) {
	v := getenv("FRESENCE_ENFORCE_TIERS")
	if v == "" {
		return c, nil
	}
	on, err := strconv.ParseBool(v)
	if err != nil {
		return c, fmt.Errorf("FRESENCE_ENFORCE_TIERS: %w, got %s", errNotBool, v)
	}
	c.EnforceTiers = on
	return c, nil
}

func withCommitGap(c Config, getenv func(string) string) (Config, error) {
	v := getenv("FRESENCE_COMMIT_GAP")
	if v == "" {
		return c, nil
	}
	d, err := time.ParseDuration(v)
	if err != nil {
		return c, fmt.Errorf("FRESENCE_COMMIT_GAP: %w", err)
	}
	if d <= 0 {
		return c, fmt.Errorf("FRESENCE_COMMIT_GAP: %w, got %s", errNotPositive, v)
	}
	c.CommitGap = d
	return c, nil
}

func withAccess(c Config, getenv func(string) string) (Config, error) {
	for entry := range strings.SplitSeq(getenv("FRESENCE_TRUSTED_PROXIES"), ",") {
		entry = strings.TrimSpace(entry)
		if entry == "" {
			continue
		}
		prefix, err := parseProxy(entry)
		if err != nil {
			return c, fmt.Errorf("FRESENCE_TRUSTED_PROXIES: %w", err)
		}
		c.TrustedProxies = append(c.TrustedProxies, prefix)
	}
	minClient, err := ParseMinClient(getenv("FRESENCE_MIN_CLIENT"))
	if err != nil {
		return c, fmt.Errorf("FRESENCE_MIN_CLIENT: %w", err)
	}
	if len(minClient) > 0 {
		c.MinClient = minClient
	}
	if v := getenv("FRESENCE_REGISTRATION_LIMIT"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n <= 0 {
			return c, fmt.Errorf("FRESENCE_REGISTRATION_LIMIT: %w, got %s", errNotPositive, v)
		}
		c.RegistrationLimit = n
	}
	return withRegistration(c, getenv)
}

func withRegistration(c Config, getenv func(string) string) (Config, error) {
	c.RegistrationProof = getenv("FRESENCE_REGISTRATION_PROOF")
	c.RegistrationKey = getenv("FRESENCE_REGISTRATION_KEY")
	c.PlayIntegrityCredentials = getenv("FRESENCE_PLAY_INTEGRITY_CREDENTIALS")
	c.PlayPackage = getenv("FRESENCE_PLAY_PACKAGE")
	for name, dst := range map[string]*uint32{
		"FRESENCE_REGISTRATION_POW_BITS":        &c.RegistrationPow.Bits,
		"FRESENCE_REGISTRATION_POW_MEMORY_KIB":  &c.RegistrationPow.MemoryKiB,
		"FRESENCE_REGISTRATION_POW_ITERATIONS":  &c.RegistrationPow.Iterations,
		"FRESENCE_REGISTRATION_POW_PARALLELISM": &c.RegistrationPow.Parallelism,
	} {
		if v := getenv(name); v != "" {
			n, err := strconv.ParseUint(v, 10, 32)
			if err != nil || n == 0 {
				return c, fmt.Errorf("%s: %w, got %s", name, errNotPositive, v)
			}
			*dst = uint32(n)
		}
	}
	if v := getenv("FRESENCE_REGISTRATION_INTEGRITY_LIMIT"); v != "" {
		n, err := strconv.Atoi(v)
		if err != nil || n <= 0 {
			return c, fmt.Errorf("FRESENCE_REGISTRATION_INTEGRITY_LIMIT: %w, got %s", errNotPositive, v)
		}
		c.RegistrationIntegrityLimit = n
	}
	return withEnforceTiers(c, getenv)
}

func parseProxy(s string) (netip.Prefix, error) {
	if prefix, err := netip.ParsePrefix(s); err == nil {
		return prefix, nil
	}
	addr, err := netip.ParseAddr(s)
	if err != nil {
		return netip.Prefix{}, fmt.Errorf("%q: %w", s, err)
	}
	return netip.PrefixFrom(addr, addr.BitLen()), nil
}

// RequiredOrigin returns FRESENCE_ORIGIN for a context that signs it into proofs or URLs, and fails when it
// is not set or not an http(s) origin.
func (c Config) RequiredOrigin() (string, error) {
	if c.Origin == "" {
		return "", fmt.Errorf("FRESENCE_ORIGIN: %w", errNotSet)
	}
	if u, err := url.Parse(c.Origin); err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return "", fmt.Errorf("FRESENCE_ORIGIN: %w", errNotOrigin)
	}
	return c.Origin, nil
}

func (c Config) validDSN() error {
	if c.DSN == "" {
		return fmt.Errorf("FRESENCE_DSN: %w", errNotSet)
	}
	if u, err := url.Parse(c.DSN); err != nil || u.Scheme != "postgres" {
		return fmt.Errorf("FRESENCE_DSN: %w", errNotPostgres)
	}
	return nil
}
