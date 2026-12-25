package platform

import (
	"log/slog"
	"os"
	"reflect"
	"regexp"
	"strings"
	"testing"
	"time"

	tracenoop "go.opentelemetry.io/otel/trace/noop"
)

func env(vars map[string]string) func(string) string {
	return func(key string) string { return vars[key] }
}

func TestLoadConfigDefaults(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(nil))
	if err != nil {
		t.Fatal(err)
	}
	want := Config{
		Addr: ":8080", LogLevel: slog.LevelInfo, ShutdownTimeout: 10 * time.Second, NATSURL: "nats://127.0.0.1:4222",
		RegistrationLimit: 5, DBMaxConns: 24, GitHubURL: "https://github.com",
	}
	if !reflect.DeepEqual(cfg, want) {
		t.Fatalf("got %+v, want %+v", cfg, want)
	}
}

func composeMediaSecret(t *testing.T) string {
	t.Helper()
	compose, err := os.ReadFile("../../compose.yaml")
	if err != nil {
		t.Fatal(err)
	}
	found := regexp.MustCompile(`FRESENCE_MEDIA_URL_SECRET:-([^}]+)\}`).FindSubmatch(compose)
	if found == nil {
		t.Fatal("compose.yaml has no default FRESENCE_MEDIA_URL_SECRET")
	}
	return string(found[1])
}

func TestPublicMediaSecretRefusedOutsideALocalOrigin(t *testing.T) {
	t.Parallel()
	secret := composeMediaSecret(t)
	for origin, local := range map[string]bool{
		"": true, "http://localhost:8080": true, "http://127.0.0.1:8090": true, "http://[::1]:8080": true,
		"http://10.0.2.2:18080": true, "http://192.168.1.10:8080": true,
		"https://presence.example.org": false, "HTTPS://presence.example.org": false, "https://localhost": false,
		"http://presence.example.org": false, "http://203.0.113.7:8080": false,
	} {
		_, err := LoadConfig(env(map[string]string{"FRESENCE_ORIGIN": origin, "FRESENCE_MEDIA_URL_SECRET": secret}))
		if (err == nil) != local {
			t.Errorf("origin %q: got %v, want accepted %v", origin, err, local)
		}
		if err != nil && (!strings.Contains(err.Error(), "FRESENCE_MEDIA_URL_SECRET") || !strings.Contains(err.Error(), "openssl rand -hex 32")) {
			t.Errorf("origin %q: error %q does not say what to set", origin, err)
		}
		own := map[string]string{"FRESENCE_ORIGIN": origin, "FRESENCE_MEDIA_URL_SECRET": strings.Repeat("a1", 32)}
		if _, err := LoadConfig(env(own)); err != nil {
			t.Errorf("origin %q with its own secret: %v", origin, err)
		}
	}
}

func TestLoadConfigReadsCommitGap(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{"FRESENCE_COMMIT_GAP": "5ms"}))
	if err != nil {
		t.Fatal(err)
	}
	if cfg.CommitGap != 5*time.Millisecond {
		t.Fatalf("commit gap %v, want 5ms", cfg.CommitGap)
	}
	if _, err := LoadConfig(env(map[string]string{"FRESENCE_COMMIT_GAP": "0s"})); err == nil {
		t.Fatal("a zero commit gap was accepted")
	}
}

func TestLoadConfigReadsRoomLogTotalLimit(t *testing.T) {
	t.Parallel()
	for value, want := range map[string]int64{"": 0, "1073741824": 1 << 30} {
		cfg, err := LoadConfig(env(map[string]string{"FRESENCE_ROOM_LOG_TOTAL_LIMIT": value}))
		if err != nil {
			t.Fatal(err)
		}
		if cfg.RoomLogTotalLimit != want {
			t.Errorf("%q: room log total limit %d, want %d", value, cfg.RoomLogTotalLimit, want)
		}
	}
}

func TestLoadConfigReadsMediaAccountQuota(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{"FRESENCE_MEDIA_ACCOUNT_QUOTA": "16777216"}))
	if err != nil {
		t.Fatal(err)
	}
	if cfg.MediaAccountQuota != 16<<20 {
		t.Fatalf("media account quota %v, want 16 MiB", cfg.MediaAccountQuota)
	}
}

func TestLoadConfigReadsRegistrationProof(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{
		"FRESENCE_REGISTRATION_PROOF": "optional", "FRESENCE_REGISTRATION_KEY": "k", "FRESENCE_REGISTRATION_INTEGRITY_LIMIT": "20",
		"FRESENCE_REGISTRATION_POW_BITS": "6", "FRESENCE_REGISTRATION_POW_MEMORY_KIB": "8192",
		"FRESENCE_REGISTRATION_POW_ITERATIONS": "3", "FRESENCE_REGISTRATION_POW_PARALLELISM": "2",
	}))
	if err != nil {
		t.Fatal(err)
	}
	want := RegistrationPow{Bits: 6, MemoryKiB: 8192, Iterations: 3, Parallelism: 2}
	if cfg.RegistrationProof != "optional" || cfg.RegistrationKey != "k" || cfg.RegistrationIntegrityLimit != 20 || cfg.RegistrationPow != want {
		t.Fatalf("got %+v", cfg)
	}
}

func TestLoadConfigReadsEnforceTiers(t *testing.T) {
	t.Parallel()
	for value, want := range map[string]bool{"": false, "false": false, "true": true, "1": true} {
		cfg, err := LoadConfig(env(map[string]string{"FRESENCE_ENFORCE_TIERS": value}))
		if err != nil || cfg.EnforceTiers != want {
			t.Errorf("FRESENCE_ENFORCE_TIERS=%q: got %v (%v), want %v", value, cfg.EnforceTiers, err, want)
		}
	}
	if _, err := LoadConfig(env(map[string]string{"FRESENCE_ENFORCE_TIERS": "maybe"})); err == nil {
		t.Error("FRESENCE_ENFORCE_TIERS=maybe was accepted")
	}
}

func TestRequiredOrigin(t *testing.T) {
	t.Parallel()
	for origin, ok := range map[string]bool{
		"": false, "fresence.ug3n.com": false, "ftp://fresence.ug3n.com": false, "https://": false,
		"https://fresence.ug3n.com": true, "http://localhost:8090": true,
	} {
		got, err := Config{Origin: origin}.RequiredOrigin()
		if (err == nil) != ok || (ok && got != origin) {
			t.Errorf("origin %q: got %q, %v, want ok %v", origin, got, err, ok)
		}
		if err != nil && !strings.Contains(err.Error(), "FRESENCE_ORIGIN") {
			t.Errorf("origin %q: error %q does not name the variable", origin, err)
		}
	}
}

func TestLoadConfigReadsEnv(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{
		"FRESENCE_ADDR":             "127.0.0.1:9000",
		"FRESENCE_LOG_LEVEL":        "debug",
		"FRESENCE_SHUTDOWN_TIMEOUT": "3s",
		"FRESENCE_DSN":              "postgres://u:p@db/fresence",
		"FRESENCE_NATS_URL":         "nats://bus:4222",
	}))
	if err != nil {
		t.Fatal(err)
	}
	want := Config{
		Addr: "127.0.0.1:9000", LogLevel: slog.LevelDebug, ShutdownTimeout: 3 * time.Second,
		DSN: "postgres://u:p@db/fresence", NATSURL: "nats://bus:4222", RegistrationLimit: 5,
		DBMaxConns: 24, GitHubURL: "https://github.com",
	}
	if !reflect.DeepEqual(cfg, want) {
		t.Fatalf("got %+v, want %+v", cfg, want)
	}
}

func TestLoadConfigReadsDBMaxConns(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{"FRESENCE_DB_MAX_CONNS": "40"}))
	if err != nil {
		t.Fatal(err)
	}
	if cfg.DBMaxConns != 40 {
		t.Fatalf("db max conns %d, want 40", cfg.DBMaxConns)
	}
	for _, bad := range []string{"0", "-3", "many"} {
		if _, err := LoadConfig(env(map[string]string{"FRESENCE_DB_MAX_CONNS": bad})); err == nil || !strings.Contains(err.Error(), "FRESENCE_DB_MAX_CONNS") {
			t.Errorf("value %q: got %v, want an error naming the variable", bad, err)
		}
	}
}

func TestLoadConfigReadsTheReleaseUpstream(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{"FRESENCE_GITHUB_URL": "http://github.test"}))
	if err != nil {
		t.Fatal(err)
	}
	if cfg.GitHubURL != "http://github.test" {
		t.Fatalf("got %+v", cfg)
	}
}

func TestLoadConfigReadsPushCredentialsPath(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{"FRESENCE_FCM_CREDENTIALS": "/run/secrets/fcm.json"}))
	if err != nil {
		t.Fatal(err)
	}
	if cfg.FCMCredentials != "/run/secrets/fcm.json" {
		t.Fatalf("got %q", cfg.FCMCredentials)
	}
}

func TestLoadConfigReadsBucketSettings(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(map[string]string{
		"FRESENCE_S3_ENDPOINT":   "https://s3.example.com",
		"FRESENCE_S3_BUCKET":     "fresence",
		"FRESENCE_S3_ACCESS_KEY": "key",
		"FRESENCE_S3_SECRET_KEY": "secret",
		"FRESENCE_S3_PATH_STYLE": "true",
	}))
	if err != nil {
		t.Fatal(err)
	}
	want := S3Config{Endpoint: "https://s3.example.com", Bucket: "fresence", AccessKey: "key", SecretKey: "secret", PathStyle: true}
	if cfg.S3 != want {
		t.Fatalf("got %+v, want %+v", cfg.S3, want)
	}
	if _, err := NewS3(cfg); err != nil {
		t.Fatal(err)
	}
	if _, err := NewS3(Config{}); err == nil || !strings.Contains(err.Error(), "FRESENCE_S3_BUCKET") {
		t.Fatalf("got %v, want an error naming FRESENCE_S3_BUCKET", err)
	}
}

func TestLoadConfigNamesInvalidVariable(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct{ key, value string }{
		{"FRESENCE_LOG_LEVEL", "loud"},
		{"FRESENCE_SHUTDOWN_TIMEOUT", "soon"},
		{"FRESENCE_SHUTDOWN_TIMEOUT", "-1s"},
		{"FRESENCE_DSN", "sqlite:///data/fresence.db"},
		{"FRESENCE_DSN", "host=db user=u"},
		{"FRESENCE_S3_PATH_STYLE", "sometimes"},
		{"FRESENCE_REGISTRATION_POW_BITS", "0"},
		{"FRESENCE_REGISTRATION_POW_MEMORY_KIB", "lots"},
		{"FRESENCE_REGISTRATION_INTEGRITY_LIMIT", "-1"},
		{"FRESENCE_MEDIA_ACCOUNT_QUOTA", "0"},
		{"FRESENCE_MEDIA_ACCOUNT_QUOTA", "big"},
		{"FRESENCE_MEDIA_TOTAL_LIMIT", "0"},
		{"FRESENCE_MEDIA_TOTAL_LIMIT", "1GB"},
		{"FRESENCE_ROOM_LOG_TOTAL_LIMIT", "0"},
		{"FRESENCE_ROOM_LOG_TOTAL_LIMIT", "1GB"},
	} {
		_, err := LoadConfig(env(map[string]string{tc.key: tc.value}))
		if err == nil || !strings.Contains(err.Error(), tc.key) {
			t.Errorf("%s=%s: got %v, want an error naming %s", tc.key, tc.value, err, tc.key)
		}
	}
}

func TestPoolRequiresDSN(t *testing.T) {
	t.Parallel()
	cfg, err := LoadConfig(env(nil))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := NewPool(cfg, tracenoop.NewTracerProvider()); err == nil || !strings.Contains(err.Error(), "FRESENCE_DSN") {
		t.Fatalf("got %v, want an error naming FRESENCE_DSN", err)
	}
}
