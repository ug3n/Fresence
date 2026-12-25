package platform

import (
	"context"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/otelconnect"
	"github.com/nats-io/nats.go"
	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/contrib/instrumentation/net/http/otelhttp"
	"go.opentelemetry.io/otel/attribute"
	"go.opentelemetry.io/otel/exporters/otlp/otlptrace/otlptracegrpc"
	metricnoop "go.opentelemetry.io/otel/metric/noop"
	"go.opentelemetry.io/otel/propagation"
	"go.opentelemetry.io/otel/sdk/resource"
	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"
)

const (
	TracerScope       = "github.com/ug3n/Fresence/server"
	serviceName       = "fresence-server"
	spanQueueSize     = 2048
	spanBatchSize     = 512
	spanFlushInterval = 5 * time.Second
	spanExportTimeout = 10 * time.Second
)

var propagator = propagation.TraceContext{}

// Propagator is the only one the server speaks: W3C tracecontext.
func Propagator() propagation.TextMapPropagator { return propagator }

const CommittedAtHeader = "Fresence-Committed-At"

type committedAtKey struct{}

// WithCommittedAt marks ctx as handling an event committed at t; delivery lag is measured from it.
func WithCommittedAt(ctx context.Context, t time.Time) context.Context {
	return context.WithValue(ctx, committedAtKey{}, t)
}

func CommittedAt(ctx context.Context) (time.Time, bool) {
	t, ok := ctx.Value(committedAtKey{}).(time.Time)
	return t, ok
}

// InjectTrace writes the trace context and the commit time of the event in ctx into a NATS header.
func InjectTrace(ctx context.Context, h nats.Header) {
	propagator.Inject(ctx, propagation.HeaderCarrier(h))
	if t, ok := CommittedAt(ctx); ok {
		h.Set(CommittedAtHeader, t.Format(time.RFC3339Nano))
	}
}

// ExtractTrace returns ctx with the remote span context and the commit time of a NATS header, if it carries them.
func ExtractTrace(ctx context.Context, h nats.Header) context.Context {
	if t, err := time.Parse(time.RFC3339Nano, h.Get(CommittedAtHeader)); err == nil {
		ctx = WithCommittedAt(ctx, t)
	}
	return propagator.Extract(ctx, propagation.HeaderCarrier(h))
}

const traceparentKey = "traceparent"

func traceparentOf(ctx context.Context) string {
	carrier := propagation.MapCarrier{}
	propagator.Inject(ctx, carrier)
	return carrier.Get(traceparentKey)
}

func withTraceparent(ctx context.Context, traceparent string) context.Context {
	return propagator.Extract(ctx, propagation.MapCarrier{traceparentKey: traceparent})
}

// StartRemoteChild starts a span under parent, a span context received over the bus. The tracer
// provider comes from the active span of ctx, so without one the span is a no-op.
func StartRemoteChild(ctx context.Context, parent trace.SpanContext, name string, opts ...trace.SpanStartOption) (context.Context, trace.Span) {
	tracer := trace.SpanFromContext(ctx).TracerProvider().Tracer(TracerScope)
	return tracer.Start(trace.ContextWithRemoteSpanContext(ctx, parent), name, opts...)
}

// TracingInterceptor opens a server span per call, a child of the caller's span when the request
// carries a valid traceparent. It must be the first interceptor, so the others log inside the span.
func TracingInterceptor(tp trace.TracerProvider) (connect.ServerInterceptor, error) {
	interceptor, err := otelconnect.NewServerInterceptor(
		otelconnect.WithTracerProvider(tp),
		otelconnect.WithPropagator(propagator),
		otelconnect.WithTrustRemote(),
		otelconnect.WithoutMetrics(),
	)
	if err != nil {
		return nil, fmt.Errorf("tracing interceptor: %w", err)
	}
	return interceptor, nil
}

// traceRoute wraps a raw HTTP route in a server span.
func traceRoute(r Route, tp trace.TracerProvider) Route {
	r.Handler = otelhttp.NewHandler(r.Handler, r.Pattern,
		otelhttp.WithTracerProvider(tp),
		otelhttp.WithPropagators(propagator),
		otelhttp.WithMeterProvider(metricnoop.NewMeterProvider()))
	return r
}

type tracerParams struct {
	fx.In
	Lifecycle fx.Lifecycle
	Config    Config
	Log       *slog.Logger
	Registry  *prometheus.Registry
	Exporter  sdktrace.SpanExporter `optional:"true"`
}

// NewTracerProvider records every trace, whatever the sampled flag of the parent says. Spans reach
// the exporter through a bounded queue that never blocks the caller; without an exporter and an
// endpoint they are recorded for the logs and dropped on end.
func NewTracerProvider(in tracerParams) (*sdktrace.TracerProvider, error) {
	opts := []sdktrace.TracerProviderOption{
		sdktrace.WithSampler(sdktrace.ParentBased(sdktrace.AlwaysSample(),
			sdktrace.WithRemoteParentSampled(sdktrace.AlwaysSample()),
			sdktrace.WithRemoteParentNotSampled(sdktrace.AlwaysSample()),
			sdktrace.WithLocalParentNotSampled(sdktrace.AlwaysSample()),
		)),
		sdktrace.WithResource(resource.NewSchemaless(attribute.String("service.name", serviceName))),
	}
	exporter := in.Exporter
	if exporter == nil && in.Config.OTLPEndpoint != "" {
		var err error
		exporter, err = otlptracegrpc.New(context.Background(),
			otlptracegrpc.WithEndpoint(in.Config.OTLPEndpoint),
			otlptracegrpc.WithInsecure(),
			otlptracegrpc.WithTimeout(spanExportTimeout),
		)
		if err != nil {
			return nil, fmt.Errorf("FRESENCE_OTLP_ENDPOINT: %w", err)
		}
	}
	if exporter != nil {
		dropped := prometheus.NewCounter(prometheus.CounterOpts{
			Name: "fresence_spans_dropped_total",
			Help: "Spans that were not exported: the queue was full or the export failed.",
		})
		if err := in.Registry.Register(dropped); err != nil {
			return nil, fmt.Errorf("register span drop counter: %w", err)
		}
		opts = append(opts, sdktrace.WithSpanProcessor(newSpanQueue(exporter, dropped, in.Log)))
	}
	tp := sdktrace.NewTracerProvider(opts...)
	in.Lifecycle.Append(fx.StopHook(tp.Shutdown))
	return tp, nil
}

// spanQueue holds at most spanQueueSize ended spans; when the exporter falls behind the oldest
// are dropped and counted. One worker exports in batches.
type spanQueue struct {
	exporter sdktrace.SpanExporter
	dropped  prometheus.Counter
	log      *slog.Logger

	mu      sync.Mutex
	pending []sdktrace.ReadOnlySpan

	exportMu sync.Mutex
	workCtx  context.Context //nolint:containedctx // bounds the worker's exports, not a request
	abandon  context.CancelFunc
	wake     chan struct{}
	stop     chan struct{}
	done     sync.WaitGroup
}

func newSpanQueue(exporter sdktrace.SpanExporter, dropped prometheus.Counter, log *slog.Logger) *spanQueue {
	workCtx, abandon := context.WithCancel(context.Background())
	q := &spanQueue{
		workCtx: workCtx, abandon: abandon,
		exporter: exporter, dropped: dropped, log: log,
		pending: make([]sdktrace.ReadOnlySpan, 0, spanQueueSize),
		wake:    make(chan struct{}, 1), stop: make(chan struct{}),
	}
	q.done.Go(q.run)
	return q
}

func (q *spanQueue) OnStart(context.Context, sdktrace.ReadWriteSpan) {}

func (q *spanQueue) OnEnd(s sdktrace.ReadOnlySpan) {
	q.mu.Lock()
	if len(q.pending) == spanQueueSize {
		copy(q.pending, q.pending[1:])
		q.pending = q.pending[:spanQueueSize-1]
		q.dropped.Inc()
	}
	q.pending = append(q.pending, s)
	full := len(q.pending) >= spanBatchSize
	q.mu.Unlock()
	if full {
		select {
		case q.wake <- struct{}{}:
		default:
		}
	}
}

func (q *spanQueue) run() {
	tick := time.NewTicker(spanFlushInterval)
	defer tick.Stop()
	for {
		select {
		case <-q.stop:
			return
		case <-tick.C:
		case <-q.wake:
		}
		_, _ = q.exportOne(q.workCtx)
	}
}

func (q *spanQueue) take() []sdktrace.ReadOnlySpan {
	q.mu.Lock()
	defer q.mu.Unlock()
	n := min(len(q.pending), spanBatchSize)
	batch := append([]sdktrace.ReadOnlySpan(nil), q.pending[:n]...)
	q.pending = q.pending[:copy(q.pending, q.pending[n:])]
	return batch
}

// exportOne sends one batch and reports how many spans it took; a failed batch is dropped.
func (q *spanQueue) exportOne(ctx context.Context) (int, error) {
	q.exportMu.Lock()
	defer q.exportMu.Unlock()
	batch := q.take()
	if len(batch) == 0 {
		return 0, nil
	}
	ctx, cancel := context.WithTimeout(ctx, spanExportTimeout)
	defer cancel()
	if err := q.exporter.ExportSpans(ctx, batch); err != nil {
		q.dropped.Add(float64(len(batch)))
		q.log.WarnContext(ctx, "tracing_export_failed", "spans", len(batch), "error", err.Error())
		return len(batch), fmt.Errorf("export %d spans: %w", len(batch), err)
	}
	return len(batch), nil
}

func (q *spanQueue) ForceFlush(ctx context.Context) error {
	for {
		n, err := q.exportOne(ctx)
		if err != nil || n == 0 {
			return err
		}
	}
}

// Shutdown abandons a batch stuck in a dead collector and flushes the rest until the first failure.
func (q *spanQueue) Shutdown(ctx context.Context) error {
	q.abandon()
	close(q.stop)
	q.done.Wait()
	err := q.ForceFlush(ctx)
	if shutdownErr := q.exporter.Shutdown(ctx); err == nil && shutdownErr != nil {
		err = fmt.Errorf("shutdown span exporter: %w", shutdownErr)
	}
	return err
}

// traceLogHandler adds the ids of the active span of the context to every record.
type traceLogHandler struct{ slog.Handler }

func (h traceLogHandler) Handle(ctx context.Context, r slog.Record) error {
	if sc := trace.SpanContextFromContext(ctx); sc.IsValid() {
		r.AddAttrs(slog.String("trace_id", sc.TraceID().String()), slog.String("span_id", sc.SpanID().String()))
	}
	return h.Handler.Handle(ctx, r) //nolint:wrapcheck // a handler passes its inner error through
}

func (h traceLogHandler) WithAttrs(attrs []slog.Attr) slog.Handler {
	return traceLogHandler{h.Handler.WithAttrs(attrs)}
}

func (h traceLogHandler) WithGroup(name string) slog.Handler {
	return traceLogHandler{h.Handler.WithGroup(name)}
}
