package platform_test

import (
	"testing"

	"go.opentelemetry.io/otel/codes"
	sdktrace "go.opentelemetry.io/otel/sdk/trace"
	"go.opentelemetry.io/otel/sdk/trace/tracetest"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

// succeeded skips failed spans: a relay that tries while the bus is down leaves an outbox.relay
// span too.
func succeeded(spans tracetest.SpanStubs, name string) (tracetest.SpanStub, bool) {
	for _, s := range spans {
		if s.Name == name && s.Status.Code != codes.Error {
			return s, true
		}
	}
	return tracetest.SpanStub{}, false
}

func TestEventRelayedAfterRestartContinuesTheRequestTrace(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	deps.Spans = platformtest.NewSpans()
	pool := newPool(t, deps.DSN)
	scratchTable(t, pool)
	if _, err := pool.Exec(t.Context(), "CREATE TABLE consumed (v bigint)"); err != nil {
		t.Fatal(err)
	}
	e := &busEnv{pool: pool}
	var tracer *sdktrace.TracerProvider
	committer, err := platformtest.Start(t, deps, fx.Populate(&e.tx, &e.outbox, &tracer))
	if err != nil {
		t.Fatal(err)
	}

	committer.Bus.Down()
	ctx, request := tracer.Tracer("test").Start(t.Context(), "request")
	if err := e.emit(ctx, 1); err != nil {
		t.Fatal(err)
	}
	request.End()
	if err := committer.Stop(); err != nil {
		t.Fatal(err)
	}

	if _, err := platformtest.Start(t, deps, consumerModule()); err != nil {
		t.Fatal(err)
	}
	spans := deps.Spans.Eventually(t, "relay and consumer spans", func(all tracetest.SpanStubs) bool {
		_, relayed := succeeded(all, "outbox.relay")
		_, consumed := succeeded(all, "bus.consume")
		return relayed && consumed
	})

	relay, _ := succeeded(spans, "outbox.relay")
	consume, _ := succeeded(spans, "bus.consume")
	want := request.SpanContext().TraceID()
	if relay.SpanContext.TraceID() != want || consume.SpanContext.TraceID() != want {
		t.Fatalf("relay is in trace %s and consumer in %s, want the request's %s",
			relay.SpanContext.TraceID(), consume.SpanContext.TraceID(), want)
	}
	if relay.Parent.SpanID() != request.SpanContext().SpanID() {
		t.Fatalf("relay parent %s, want the request span %s", relay.Parent.SpanID(), request.SpanContext().SpanID())
	}
	if relay.SpanKind != trace.SpanKindProducer || consume.Parent.SpanID() != relay.SpanContext.SpanID() {
		t.Fatalf("consumer parent %s, want the relay span %s", consume.Parent.SpanID(), relay.SpanContext.SpanID())
	}
}
