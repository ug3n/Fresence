package platform

import (
	"cmp"
	"context"
	"io"
	"log/slog"
	"net/http"
	"os"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"
	"go.uber.org/fx/fxevent"

	"github.com/ug3n/Fresence/server/migrations"
)

type Clock interface {
	Now() time.Time
}

type systemClock struct{}

func (systemClock) Now() time.Time { return time.Now() }

func NewLogger(cfg Config) *slog.Logger {
	return NewLoggerTo(os.Stderr, cfg.LogLevel)
}

// NewLoggerTo writes JSON lines to w; a line logged with the context of an active span carries its ids.
func NewLoggerTo(w io.Writer, level slog.Level) *slog.Logger {
	return slog.New(traceLogHandler{slog.NewJSONHandler(w, &slog.HandlerOptions{Level: level})})
}

func FxLogger(log *slog.Logger) fxevent.Logger {
	l := &fxevent.SlogLogger{Logger: log}
	l.UseLogLevel(slog.LevelDebug)
	return l
}

func ProvideRPC(constructor any) fx.Option {
	return fx.Provide(fx.Annotate(constructor, fx.ResultTags(`group:"rpc"`)))
}

func ProvideRoute(constructor any) fx.Option {
	return fx.Provide(fx.Annotate(constructor, fx.ResultTags(`group:"http"`)))
}

// Start hooks run in the order of the invokes: the schema is current and the bus is up before the
// subscribers, then the relay and the listener start. Subscribers go first: the stream drops a message
// that no consumer exists for.
var Module = fx.Module("platform",
	fx.Provide(
		func() (Config, error) { return LoadConfig(os.Getenv) },
		NewLogger,
		NewTracerProvider,
		func(tp *sdktrace.TracerProvider) trace.TracerProvider { return tp },
		func() Clock { return systemClock{} },
		func() Migrations { return Migrations{FS: migrations.FS} },
		NewPool,
		NewTxManager,
		NewClientAddress,
		NewRPCBodies,
		NewOutbox,
		NewOutboxSpan,
		NewMigrator,
		NewBus,
		NewRelay,
		fx.Annotate(NewSubscribers, fx.ParamTags(`group:"subscribers"`)),
		newReadinessChecks,
		fx.Annotate(
			func(registrations []RPCRegistration, tp trace.TracerProvider, log *slog.Logger, clock Clock, auth Authenticator, cfg Config, calls CallObserver, registry *prometheus.Registry, extra []connect.ServerInterceptor) (*connect.Server, error) {
				tracing, err := TracingInterceptor(tp)
				if err != nil {
					return nil, err
				}
				chain := []connect.ServerInterceptor{
					tracing, LoggingInterceptor(log, clock), MetricsInterceptor(registry), RecoveryInterceptor,
					DeadlineInterceptor(cmp.Or(cfg.UnaryTimeout, defaultUnaryTimeout)), ClientVersionGate(cfg.MinClient), AccessInterceptor(auth), ObserveCalls(calls, cfg.StreamSeenEvery),
				}
				return NewRPCServer(registrations, append(chain, extra...)...), nil
			},
			fx.ParamTags(`group:"rpc"`, ``, ``, ``, `optional:"true"`, ``, `optional:"true"`, ``, `group:"interceptors"`),
		),
		NewS3,
		NewMetricsRegistry,
		fx.Annotate(NewTierGate, fx.ParamTags(``, `optional:"true"`, ``)),
		fx.Annotate(NewRawGuard, fx.ParamTags(``, `optional:"true"`, ``)),
		fx.Annotate(
			func(server *connect.Server, bodies *RPCBodies, tp trace.TracerProvider, registry *prometheus.Registry, routes []Route) http.Handler {
				return refuseProtocolTwo(NewMux(server, bodies, tp, registry, routes))
			},
			fx.ParamTags(``, ``, ``, ``, `group:"http"`),
		),
		NewHTTPServer,
		NewMetricsServer,
	),
	ProvideRoute(JoinPageRoute),
	ProvideRoute(LinkPageRoute),
	fx.Invoke(
		func(lc fx.Lifecycle, pool *pgxpool.Pool) {
			lc.Append(fx.StartStopHook(
				func(ctx context.Context) error { return PingPool(ctx, pool) },
				pool.Close,
			))
		},
		registerOutboxMetrics,
		registerPoolMetrics,
		func(lc fx.Lifecycle, m *Migrator) { lc.Append(fx.StartHook(m.Up)) },
		func(lc fx.Lifecycle, b *Bus) { lc.Append(fx.StartStopHook(b.Start, b.Stop)) },
		func(lc fx.Lifecycle, s *Subscribers) { lc.Append(fx.StartStopHook(s.Start, s.Stop)) },
		func(lc fx.Lifecycle, r *Relay) { lc.Append(fx.StartStopHook(r.Start, r.Stop)) },
		func(lc fx.Lifecycle, s *MetricsServer) { lc.Append(fx.StartStopHook(s.Start, s.Stop)) },
		func(lc fx.Lifecycle, s *HTTPServer) { lc.Append(fx.StartStopHook(s.Start, s.Stop)) },
	),
)
