package platformtest

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connectinprocess"
	"connectrpc.com/connect/v2/connectproto"
	"github.com/prometheus/client_golang/prometheus"
	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.uber.org/fx"
	"google.golang.org/genproto/googleapis/rpc/errdetails"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// Origin is the server origin the test app is configured with.
const Origin = "https://fresence.test"

type Deps struct {
	DSN  string
	NATS *NATSServer
	// Tune adjusts the config of every app started on these deps.
	Tune func(*platform.Config)
	// Spans, when set, receives the spans of every app started on these deps; without it apps export none.
	Spans *Spans
	// Direct connects apps to Postgres and NATS without the outage proxies, which add a copy loop per
	// connection; App.DB and App.Bus are nil. For load measurements only.
	Direct bool
}

func NewDeps(t *testing.T) Deps {
	t.Helper()
	return Deps{DSN: Postgres(t), NATS: NATS(t)}
}

// TestApp is the full fx app of fresence-server. Postgres and NATS are reached through proxies, so
// a test can take either down.
type TestApp struct {
	Client *connect.Client
	URL    string
	// MetricsURL serves /metrics, which the listener behind URL does not.
	MetricsURL string
	// ListenURL is the app's own listener, which a stop shuts down; the server behind URL outlives the app.
	ListenURL string
	DB        *Proxy
	Bus       *Proxy
	Logs      *Logs
	Spans     *Spans

	stop func(time.Duration) error
}

const defaultStopTimeout = 15 * time.Second

// Stop stops the app before the test ends; the cleanup then does nothing.
func (a *TestApp) Stop() error {
	return a.stop(defaultStopTimeout)
}

// StopWithin is Stop with a shorter shutdown deadline, for tests of what a stop does when it runs out of time.
func (a *TestApp) StopWithin(timeout time.Duration) error {
	return a.stop(timeout)
}

// App starts platform.Module and modules on fresh dependencies and stops them when the test ends.
func App(t *testing.T, modules ...fx.Option) *TestApp {
	t.Helper()
	a, err := Start(t, NewDeps(t), modules...)
	if err != nil {
		t.Fatal(err)
	}
	return a
}

// Start starts the app on deps shared with other apps and returns the startup error, if any.
func Start(t *testing.T, deps Deps, modules ...fx.Option) (*TestApp, error) {
	t.Helper()
	dsn, err := url.Parse(deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	a := &TestApp{Logs: &Logs{}}
	natsAddr := strings.TrimPrefix(deps.NATS.URL(), "nats://")
	if !deps.Direct {
		a.DB = NewProxy(t, dsn.Host)
		a.Bus = NewProxy(t, natsAddr)
		dsn.Host = a.DB.Addr()
		natsAddr = a.Bus.Addr()
	}
	cfg := platform.Config{
		Addr:              "127.0.0.1:0",
		LogLevel:          slog.LevelDebug,
		ShutdownTimeout:   5 * time.Second,
		DSN:               dsn.String(),
		NATSURL:           "nats://" + natsAddr,
		Origin:            Origin,
		RegistrationLimit: 5,
	}

	if deps.Tune != nil {
		deps.Tune(&cfg)
	}
	a.Spans = deps.Spans
	var server *connect.Server
	var handler http.Handler
	var tracer *sdktrace.TracerProvider
	var registry *prometheus.Registry
	var listener *platform.HTTPServer
	app := fx.New(append([]fx.Option{
		platform.Module,
		fx.Replace(cfg),
		fx.Decorate(func() *slog.Logger { return platform.NewLoggerTo(a.Logs, cfg.LogLevel) }),
		deps.Spans.export(),
		fx.NopLogger,
		fx.Populate(&server, &handler, &tracer, &registry, &listener),
	}, modules...)...)
	if err := app.Err(); err != nil {
		return a, fmt.Errorf("start app: %w", err)
	}
	if deps.Spans != nil {
		deps.Spans.track(tracer)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if err := app.Start(ctx); err != nil {
		return a, fmt.Errorf("start app: %w", err)
	}
	var stopOnce sync.Once
	a.stop = func(timeout time.Duration) error {
		var err error
		stopOnce.Do(func() {
			ctx, cancel := context.WithTimeout(context.Background(), timeout)
			defer cancel()
			if stopErr := app.Stop(ctx); stopErr != nil {
				err = fmt.Errorf("stop app: %w", stopErr)
			}
		})
		return err
	}
	t.Cleanup(func() {
		if err := a.Stop(); err != nil {
			t.Errorf("stop app: %v", err)
		}
	})
	a.Client = connect.NewClient(connectinprocess.New(server))
	srv := httptest.NewServer(handler)
	t.Cleanup(srv.Close)
	a.URL = srv.URL
	a.ListenURL = "http://" + listener.Addr().String()
	metrics := httptest.NewServer(platform.MetricsHandler(registry))
	t.Cleanup(metrics.Close)
	a.MetricsURL = metrics.URL
	return a, nil
}

// Logs collects the JSON log lines of an app.
type Logs struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (l *Logs) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	n, _ := l.buf.Write(p)
	return n, nil
}

func (l *Logs) Messages() []string {
	l.mu.Lock()
	defer l.mu.Unlock()
	var out []string
	for raw := range strings.SplitSeq(l.buf.String(), "\n") {
		var line struct {
			Msg string `json:"msg"`
		}
		if json.Unmarshal([]byte(raw), &line) == nil {
			out = append(out, line.Msg)
		}
	}
	return out
}

// ErrorInfo is the ErrorInfo detail of a Connect error, nil when there is none.
func ErrorInfo(err error) *errdetails.ErrorInfo {
	var ce *connect.Error
	if !errors.As(err, &ce) {
		return nil
	}
	for _, d := range ce.Details() {
		msg, uerr := connectproto.UnmarshalErrorDetail(d)
		if info, ok := msg.(*errdetails.ErrorInfo); uerr == nil && ok {
			return info
		}
	}
	return nil
}

// Expect fails the test unless err is a Connect error of code with the ErrorInfo reason.
func Expect(tb testing.TB, err error, code connect.Code, reason string) {
	tb.Helper()
	got := ErrorInfo(err).GetReason()
	if err == nil || connect.CodeOf(err) != code || got != reason {
		tb.Fatalf("got %v (reason %q), want code %v reason %q", err, got, code, reason)
	}
}

const eventuallyTimeout = 15 * time.Second

// Eventually polls ok until it holds and fails the test after 15 s, naming what it waited for.
func Eventually(tb testing.TB, what string, ok func() bool) {
	tb.Helper()
	deadline := time.Now().Add(eventuallyTimeout)
	for !ok() {
		if time.Now().After(deadline) {
			tb.Fatalf("not within %s: %s", eventuallyTimeout, what)
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func (l *Logs) Lines(msg string) []map[string]any {
	l.mu.Lock()
	defer l.mu.Unlock()
	var out []map[string]any
	for raw := range strings.SplitSeq(l.buf.String(), "\n") {
		var line map[string]any
		if json.Unmarshal([]byte(raw), &line) == nil && line["msg"] == msg {
			out = append(out, line)
		}
	}
	return out
}
