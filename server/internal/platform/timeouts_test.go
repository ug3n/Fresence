package platform_test

import (
	"context"
	"fmt"
	"net/url"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5"
	"go.opentelemetry.io/otel/trace/noop"
	"go.uber.org/fx"

	healthv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1/healthv1connect"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	schemaLock = 7_310_000
	relayLock  = 7_310_001
)

func sessionSetting(t *testing.T, dsn, name string) string {
	t.Helper()
	pool, err := platform.NewPool(platform.Config{DSN: dsn}, noop.NewTracerProvider())
	if err != nil {
		t.Fatal(err)
	}
	defer pool.Close()
	var value string
	if err := pool.QueryRow(t.Context(), "SELECT current_setting($1)", name).Scan(&value); err != nil {
		t.Fatal(err)
	}
	return value
}

func withParams(t *testing.T, dsn string, params map[string]string) string {
	t.Helper()
	u, err := url.Parse(dsn)
	if err != nil {
		t.Fatal(err)
	}
	q := u.Query()
	for name, value := range params {
		q.Set(name, value)
	}
	u.RawQuery = q.Encode()
	return u.String()
}

func holdLock(t *testing.T, dsn string, key int) (release func()) {
	t.Helper()
	conn, err := pgx.Connect(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := conn.Exec(t.Context(), "SELECT pg_advisory_lock($1)", key); err != nil {
		t.Fatal(err)
	}
	release = func() { _ = conn.Close(context.Background()) }
	t.Cleanup(release)
	return release
}

func TestPoolSessionsDoNotWaitForeverInTheDatabase(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	for name, want := range map[string]string{"statement_timeout": "15s", "lock_timeout": "10s", "idle_in_transaction_session_timeout": "1min"} {
		if got := sessionSetting(t, dsn, name); got != want {
			t.Errorf("%s = %s, want %s", name, got, want)
		}
	}
	own := withParams(t, dsn, map[string]string{"statement_timeout": "2min"})
	if got := sessionSetting(t, own, "statement_timeout"); got != "2min" {
		t.Errorf("statement_timeout of a DSN that names it = %s, want 2min", got)
	}
}

var shortLimits = map[string]string{"statement_timeout": "200ms", "lock_timeout": "200ms"}

func TestMigrationOutlastsThePoolLimits(t *testing.T) {
	t.Parallel()
	dsn := platformtest.EmptyPostgres(t)
	deps := platformtest.Deps{DSN: withParams(t, dsn, shortLimits), NATS: platformtest.NATS(t)}
	release := holdLock(t, dsn, schemaLock)
	time.AfterFunc(600*time.Millisecond, release)
	slow := withMigration(t, map[string]string{
		fmt.Sprintf("%05d_platform_slow.sql", nextVersion(t)): "-- +goose Up\nSELECT pg_sleep(0.6);\n",
	})
	if _, err := platformtest.Start(t, deps, fx.Replace(slow)); err != nil {
		t.Fatal(err)
	}
}

func TestStandbyRelayWaitsForTheLockPastThePoolLimits(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	release := holdLock(t, deps.DSN, relayLock)
	deps.DSN = withParams(t, deps.DSN, shortLimits)
	app, err := platformtest.Start(t, deps)
	if err != nil {
		t.Fatal(err)
	}
	time.Sleep(time.Second)
	if failed := app.Logs.Lines("outbox_relay_failed"); len(failed) != 0 {
		t.Fatalf("the standby relay gave up waiting: %v", failed[0])
	}
	release()
	platformtest.Eventually(t, "the relay leads", func() bool { return len(app.Logs.Lines("outbox_relay_leading")) == 1 })
}

func hangingCheck(seen chan<- time.Duration) fx.Option {
	method := healthv1.File_fresence_health_v1_health_proto.Services().Get(0).Methods().Get(0)
	spec := connect.Spec{StreamType: connect.StreamTypeUnary, Schema: method, Procedure: healthv1connect.HealthServiceCheckProcedure}
	return platform.ProvideRPC(func() platform.RPCRegistration {
		return func(s *connect.Server) {
			s.Register(connect.Method{Spec: spec, Handler: func(ctx context.Context, _ connect.Spec, _ connect.ServerStream) error {
				deadline, ok := ctx.Deadline()
				if !ok {
					seen <- 0
					return nil
				}
				seen <- time.Until(deadline)
				<-ctx.Done()
				return fmt.Errorf("query: %w", ctx.Err())
			}})
		}
	})
}

func TestUnaryCallThatHangsEndsAtTheServerDeadline(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) { c.UnaryTimeout = 300 * time.Millisecond }
	seen := make(chan time.Duration, 1)
	app, err := platformtest.Start(t, deps, hangingCheck(seen))
	if err != nil {
		t.Fatal(err)
	}
	_, err = healthv1connect.NewHealthServiceClient(app.Client).Check(t.Context(), &healthv1.CheckRequest{})
	if left := <-seen; left <= 0 {
		t.Fatal("the handler ran with no deadline")
	}
	platformtest.Expect(t, err, connect.CodeDeadlineExceeded, "")
}
