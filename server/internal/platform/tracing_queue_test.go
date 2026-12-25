package platform

import (
	"context"
	"fmt"
	"log/slog"
	"sync"
	"testing"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	dto "github.com/prometheus/client_model/go"
	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.uber.org/fx/fxtest"
)

const (
	flood             = 5000
	oneStuckExportEnd = spanExportTimeout
	recentlyExported  = 1000
)

type stuckExporter struct {
	release chan struct{}

	mu    sync.Mutex
	names map[string]bool
}

func (e *stuckExporter) ExportSpans(ctx context.Context, spans []sdktrace.ReadOnlySpan) error {
	select {
	case <-e.release:
	case <-ctx.Done():
		return fmt.Errorf("export: %w", ctx.Err())
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	for _, s := range spans {
		e.names[s.Name()] = true
	}
	return nil
}

func (*stuckExporter) Shutdown(context.Context) error { return nil }

func counterValue(t *testing.T, c prometheus.Counter) float64 {
	t.Helper()
	var m dto.Metric
	if err := c.Write(&m); err != nil {
		t.Fatal(err)
	}
	return m.GetCounter().GetValue()
}

func endSpans(t *testing.T, tp *sdktrace.TracerProvider, n int) {
	t.Helper()
	tracer := tp.Tracer("test")
	start := time.Now()
	for i := range n {
		_, span := tracer.Start(t.Context(), fmt.Sprintf("span-%d", i))
		span.End()
	}
	if took := time.Since(start); took >= oneStuckExportEnd {
		t.Fatalf("%d spans took %s to start and end, want the caller never to wait for export", n, took)
	}
}

func TestStuckExporterDropsTheOldestSpansAndCountsThem(t *testing.T) {
	t.Parallel()
	exporter := &stuckExporter{release: make(chan struct{}), names: map[string]bool{}}
	dropped := prometheus.NewCounter(prometheus.CounterOpts{Name: "dropped"})
	queue := newSpanQueue(exporter, dropped, slog.New(slog.DiscardHandler))
	tp := sdktrace.NewTracerProvider(sdktrace.WithSpanProcessor(queue))

	endSpans(t, tp, flood)
	if got := counterValue(t, dropped); got < flood-spanQueueSize-spanBatchSize {
		t.Fatalf("%v spans dropped of %d with a queue of %d, want the overflow counted", got, flood, spanQueueSize)
	}

	close(exporter.release)
	if err := tp.ForceFlush(t.Context()); err != nil {
		t.Fatal(err)
	}
	exporter.mu.Lock()
	defer exporter.mu.Unlock()
	if got := float64(len(exporter.names)) + counterValue(t, dropped); got != flood {
		t.Fatalf("exported plus dropped is %v, want all %d", got, flood)
	}
	for i := flood - recentlyExported; i < flood; i++ {
		if !exporter.names[fmt.Sprintf("span-%d", i)] {
			t.Fatalf("span-%d was dropped, want the newest spans kept", i)
		}
	}
}

func TestUnreachableCollectorDoesNotSlowSpansAndCountsDrops(t *testing.T) {
	t.Parallel()
	registry := prometheus.NewRegistry()
	tp, err := NewTracerProvider(tracerParams{
		Lifecycle: fxtest.NewLifecycle(t),
		Config:    Config{OTLPEndpoint: "127.0.0.1:1"},
		Log:       slog.New(slog.DiscardHandler),
		Registry:  registry,
	})
	if err != nil {
		t.Fatal(err)
	}

	endSpans(t, tp, flood)

	families, err := registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range families {
		if f.GetName() == "fresence_spans_dropped_total" {
			if f.GetMetric()[0].GetCounter().GetValue() == 0 {
				t.Fatal("no spans counted as dropped while the collector is down")
			}
			return
		}
	}
	t.Fatal("fresence_spans_dropped_total is not in the registry")
}
