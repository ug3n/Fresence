package platform

import (
	"context"
	"log/slog"
	"net"
	"net/http"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/collectors"
	"github.com/prometheus/client_golang/prometheus/promhttp"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform/internal/db"
)

const (
	scrapeQueryTimeout = 5 * time.Second
)

// NewMetricsRegistry is where every context registers its metrics; /metrics serves it.
func NewMetricsRegistry() *prometheus.Registry {
	registry := prometheus.NewRegistry()
	registry.MustRegister(collectors.NewGoCollector(), collectors.NewProcessCollector(collectors.ProcessCollectorOpts{}))
	return registry
}

// MetricsHandler serves the registry without authentication, so it never shares a listener with the API.
func MetricsHandler(registry *prometheus.Registry) http.Handler {
	mux := http.NewServeMux()
	mux.Handle("GET /metrics", promhttp.HandlerFor(registry, promhttp.HandlerOpts{}))
	return mux
}

// MetricsServer is the listener of Config.MetricsAddr; without one it does nothing.
type MetricsServer struct{ http *HTTPServer }

func NewMetricsServer(cfg Config, log *slog.Logger, registry *prometheus.Registry, app fx.Shutdowner) *MetricsServer {
	if cfg.MetricsAddr == "" {
		return &MetricsServer{}
	}
	cfg.Addr = cfg.MetricsAddr
	return &MetricsServer{http: NewHTTPServer(cfg, log.With("listener", "metrics"), MetricsHandler(registry), app)}
}

func (s *MetricsServer) Start(ctx context.Context) error {
	if s.http == nil {
		return nil
	}
	return s.http.Start(ctx)
}

func (s *MetricsServer) Stop(ctx context.Context) error {
	if s.http == nil {
		return nil
	}
	return s.http.Stop(ctx)
}

// Addr is nil without a listener.
func (s *MetricsServer) Addr() net.Addr {
	if s.http == nil {
		return nil
	}
	return s.http.Addr()
}

var rpcDurationBuckets = []float64{0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10}

// MetricsInterceptor counts finished calls by procedure and code and times unary calls; a stream would
// skew the durations with its lifetime. The time a message takes to cross the client's network is left out.
// It runs outside RecoveryInterceptor, so a panic counts as internal.
func MetricsInterceptor(registry *prometheus.Registry) connect.ServerInterceptor {
	calls := prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "fresence_rpc_calls_total", Help: "Finished Connect calls by procedure and result code.",
	}, []string{"procedure", "code"})
	duration := prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name: "fresence_rpc_duration_seconds", Help: "Duration of unary Connect calls by procedure.", Buckets: rpcDurationBuckets,
	}, []string{"procedure"})
	registry.MustRegister(calls, duration)
	return func(next connect.ServerFunc) connect.ServerFunc {
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			unary := spec.StreamType == connect.StreamTypeUnary
			timed := &transferTimer{ServerStream: stream}
			if unary {
				stream = timed
			}
			start := time.Now()
			err := next(ctx, spec, stream)
			calls.WithLabelValues(spec.Procedure, codeName(err)).Inc()
			if unary {
				duration.WithLabelValues(spec.Procedure).Observe((time.Since(start) - timed.spent).Seconds())
			}
			return err
		}
	}
}

type transferTimer struct {
	connect.ServerStream
	spent time.Duration
}

func (t *transferTimer) Receive(msg any) error {
	defer t.add(time.Now())
	return t.ServerStream.Receive(msg) //nolint:wrapcheck // the errors of the stream pass as they are
}

func (t *transferTimer) Send(msg any) error {
	defer t.add(time.Now())
	return t.ServerStream.Send(msg) //nolint:wrapcheck // the errors of the stream pass as they are
}

func (t *transferTimer) add(since time.Time) { t.spent += time.Since(since) }

// poolStats exports the pgx pool counters, read from memory on every scrape. A wait total that grows
// next to an acquired gauge at the max means the pool is the limit.
type poolStats struct {
	pool      *pgxpool.Pool
	acquired  *prometheus.Desc
	idle      *prometheus.Desc
	max       *prometheus.Desc
	acquires  *prometheus.Desc
	empty     *prometheus.Desc
	waitTotal *prometheus.Desc
}

func registerPoolMetrics(registry *prometheus.Registry, pool *pgxpool.Pool) {
	desc := func(name, help string) *prometheus.Desc { return prometheus.NewDesc(name, help, nil, nil) }
	registry.MustRegister(&poolStats{
		pool:      pool,
		acquired:  desc("fresence_db_pool_acquired", "Postgres connections in use."),
		idle:      desc("fresence_db_pool_idle", "Postgres connections open and idle."),
		max:       desc("fresence_db_pool_max", "Configured size of the Postgres pool, FRESENCE_DB_MAX_CONNS."),
		acquires:  desc("fresence_db_pool_acquires_total", "Successful connection acquires."),
		empty:     desc("fresence_db_pool_empty_acquires_total", "Acquires that found no idle connection and waited or dialed."),
		waitTotal: desc("fresence_db_pool_wait_seconds_total", "Time spent acquiring connections, summed over all acquires."),
	})
}

func (p *poolStats) Describe(ch chan<- *prometheus.Desc) {
	for _, d := range []*prometheus.Desc{p.acquired, p.idle, p.max, p.acquires, p.empty, p.waitTotal} {
		ch <- d
	}
}

func (p *poolStats) Collect(ch chan<- prometheus.Metric) {
	st := p.pool.Stat()
	ch <- prometheus.MustNewConstMetric(p.acquired, prometheus.GaugeValue, float64(st.AcquiredConns()))
	ch <- prometheus.MustNewConstMetric(p.idle, prometheus.GaugeValue, float64(st.IdleConns()))
	ch <- prometheus.MustNewConstMetric(p.max, prometheus.GaugeValue, float64(st.MaxConns()))
	ch <- prometheus.MustNewConstMetric(p.acquires, prometheus.CounterValue, float64(st.AcquireCount()))
	ch <- prometheus.MustNewConstMetric(p.empty, prometheus.CounterValue, float64(st.EmptyAcquireCount()))
	ch <- prometheus.MustNewConstMetric(p.waitTotal, prometheus.CounterValue, st.AcquireDuration().Seconds())
}

// outboxBacklog reads the events committed and not yet relayed from the database on every scrape, so any
// replica reports it, including when the relay leader is the one that is stuck.
type outboxBacklog struct {
	pool    *pgxpool.Pool
	clock   Clock
	log     *slog.Logger
	pending *prometheus.Desc
	oldest  *prometheus.Desc
}

func registerOutboxMetrics(registry *prometheus.Registry, pool *pgxpool.Pool, clock Clock, log *slog.Logger) {
	registry.MustRegister(&outboxBacklog{
		pool: pool, clock: clock, log: log,
		pending: prometheus.NewDesc("fresence_outbox_pending", "Committed events not yet relayed to the bus.", nil, nil),
		oldest:  prometheus.NewDesc("fresence_outbox_oldest_seconds", "Age of the oldest committed event not yet relayed, 0 when none.", nil, nil),
	})
}

func (o *outboxBacklog) Describe(ch chan<- *prometheus.Desc) {
	ch <- o.pending
	ch <- o.oldest
}

func (o *outboxBacklog) Collect(ch chan<- prometheus.Metric) {
	ctx, cancel := context.WithTimeout(context.Background(), scrapeQueryTimeout)
	defer cancel()
	row, err := db.New(o.pool).OutboxBacklog(ctx)
	if err != nil {
		o.log.Warn("outbox_backlog_read_failed", "error", err.Error())
		return
	}
	age := 0.0
	if row.Oldest.Valid {
		age = max(0, o.clock.Now().Sub(row.Oldest.Time).Seconds())
	}
	ch <- prometheus.MustNewConstMetric(o.pending, prometheus.GaugeValue, float64(row.Pending))
	ch <- prometheus.MustNewConstMetric(o.oldest, prometheus.GaugeValue, age)
}
