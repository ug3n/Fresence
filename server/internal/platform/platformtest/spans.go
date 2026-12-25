package platformtest

import (
	"context"
	"sync"
	"testing"

	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.opentelemetry.io/otel/sdk/trace/tracetest"
	"go.uber.org/fx"
)

// Spans collects the spans of every app started on the same Deps, so a trace that crosses replicas
// is read in one place.
type Spans struct {
	exporter *keepOnShutdown

	mu        sync.Mutex
	providers []*sdktrace.TracerProvider
}

func NewSpans() *Spans {
	return &Spans{exporter: &keepOnShutdown{InMemoryExporter: tracetest.NewInMemoryExporter()}}
}

func (s *Spans) export() fx.Option {
	if s == nil {
		return fx.Options()
	}
	return fx.Provide(func() sdktrace.SpanExporter { return s.exporter })
}

// keepOnShutdown keeps spans when an app stops, which the in-memory exporter would drop.
type keepOnShutdown struct{ *tracetest.InMemoryExporter }

func (*keepOnShutdown) Shutdown(context.Context) error { return nil }

func (s *Spans) track(tp *sdktrace.TracerProvider) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.providers = append(s.providers, tp)
}

// Ended returns every span that has ended so far.
func (s *Spans) Ended(tb testing.TB) tracetest.SpanStubs {
	tb.Helper()
	s.mu.Lock()
	providers := append([]*sdktrace.TracerProvider(nil), s.providers...)
	s.mu.Unlock()
	for _, tp := range providers {
		if err := tp.ForceFlush(tb.Context()); err != nil {
			tb.Fatal(err)
		}
	}
	return s.exporter.GetSpans()
}

// Eventually polls until ok holds for the ended spans.
func (s *Spans) Eventually(tb testing.TB, what string, ok func(tracetest.SpanStubs) bool) tracetest.SpanStubs {
	tb.Helper()
	var spans tracetest.SpanStubs
	Eventually(tb, what, func() bool {
		spans = s.Ended(tb)
		return ok(spans)
	})
	return spans
}
