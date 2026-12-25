package platform_test

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"testing"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"go.opentelemetry.io/otel/sdk/trace/tracetest"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"

	healthv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	probeQuery = "/test.v1.Probe/Query"
	probeFail  = "/test.v1.Probe/Fail"

	clientTraceID = "0af7651916cd43dd8448eb211c80319c"
	clientSpanID  = "b7ad6b7169203331"
)

func clientTraceparent(flags string) string {
	return "00-" + clientTraceID + "-" + clientSpanID + "-" + flags
}

// probeModule serves two procedures on the schema of the health check: Query runs a statement
// and logs, Fail logs and fails with an internal error.
func probeModule() fx.Option {
	return platform.ProvideRPC(func(pool *pgxpool.Pool, log *slog.Logger) platform.RPCRegistration {
		schema := healthv1.File_fresence_health_v1_health_proto.Services().ByName("HealthService").Methods().ByName("Check")
		method := func(procedure string, handle func(ctx context.Context) error) connect.Method {
			spec := connect.Spec{StreamType: connect.StreamTypeUnary, Schema: schema, Procedure: procedure}
			return connect.Method{Spec: spec, Handler: func(ctx context.Context, _ connect.Spec, stream connect.ServerStream) error {
				if err := stream.Receive(&healthv1.CheckRequest{}); err != nil {
					return err
				}
				log.InfoContext(ctx, "probe_called", "procedure", procedure)
				if err := handle(ctx); err != nil {
					return err
				}
				return stream.Send(&healthv1.CheckResponse{})
			}}
		}
		return func(s *connect.Server) {
			s.Register(method(probeQuery, func(ctx context.Context) error {
				_, err := pool.Exec(ctx, "SELECT 1")
				return err
			}))
			s.Register(method(probeFail, func(context.Context) error {
				return connect.NewError(connect.CodeInternal, "boom")
			}))
		}
	})
}

func tracedApp(t *testing.T) *platformtest.TestApp {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Spans = platformtest.NewSpans()
	app, err := platformtest.Start(t, deps, probeModule())
	if err != nil {
		t.Fatal(err)
	}
	return app
}

func call(t *testing.T, app *platformtest.TestApp, procedure, traceparent string) int {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodPost, app.URL+procedure, strings.NewReader("{}"))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	if traceparent != "" {
		req.Header.Set("Traceparent", traceparent)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, resp.Body)
	return resp.StatusCode
}

func serverSpan(spans tracetest.SpanStubs, procedure string) (tracetest.SpanStub, bool) {
	for _, s := range spans {
		if s.SpanKind == trace.SpanKindServer && strings.HasSuffix(procedure, "/"+s.Name) {
			return s, true
		}
	}
	return tracetest.SpanStub{}, false
}

func waitServerSpan(t *testing.T, app *platformtest.TestApp, procedure string) tracetest.SpanStub {
	t.Helper()
	spans := app.Spans.Eventually(t, "server span of "+procedure, func(all tracetest.SpanStubs) bool {
		_, ok := serverSpan(all, procedure)
		return ok
	})
	span, _ := serverSpan(spans, procedure)
	return span
}

func TestServerSpanContinuesTheClientTrace(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	if status := call(t, app, probeQuery, clientTraceparent("01")); status != http.StatusOK {
		t.Fatalf("status %d", status)
	}
	span := waitServerSpan(t, app, probeQuery)
	if got := span.SpanContext.TraceID().String(); got != clientTraceID {
		t.Fatalf("trace id %s, want the client's %s", got, clientTraceID)
	}
	if got := span.Parent.SpanID().String(); got != clientSpanID {
		t.Fatalf("parent span %s, want the client's %s", got, clientSpanID)
	}
}

func TestMalformedTraceparentStartsANewTrace(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	for _, bad := range []string{"garbage", "00-" + clientTraceID + "-" + clientSpanID, "00-00000000000000000000000000000000-" + clientSpanID + "-01"} {
		if status := call(t, app, probeQuery, bad); status != http.StatusOK {
			t.Fatalf("traceparent %q: status %d", bad, status)
		}
	}
	spans := app.Spans.Eventually(t, "three server spans", func(all tracetest.SpanStubs) bool {
		n := 0
		for _, s := range all {
			if s.SpanKind == trace.SpanKindServer {
				n++
			}
		}
		return n == 3
	})
	for _, s := range spans {
		if s.SpanKind != trace.SpanKindServer {
			continue
		}
		if !s.SpanContext.TraceID().IsValid() || s.SpanContext.TraceID().String() == clientTraceID || s.Parent.IsValid() {
			t.Fatalf("span %s: trace %s parent %s, want a new trace without parent", s.Name, s.SpanContext.TraceID(), s.Parent.SpanID())
		}
	}
}

func TestUnsampledClientTraceIsStillRecorded(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	call(t, app, probeQuery, clientTraceparent("00"))
	span := waitServerSpan(t, app, probeQuery)
	if got := span.SpanContext.TraceID().String(); got != clientTraceID {
		t.Fatalf("trace id %s, want the client's %s", got, clientTraceID)
	}
	if !span.SpanContext.IsSampled() {
		t.Fatal("span context of an unsampled client trace is not sampled")
	}
}

func TestFailedRequestLinesCarryTheTraceID(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	if status := call(t, app, probeFail, ""); status != http.StatusInternalServerError {
		t.Fatalf("status %d, want 500", status)
	}
	span := waitServerSpan(t, app, probeFail)
	want := span.SpanContext.TraceID().String()
	for _, msg := range []string{"probe_called", "rpc_request_handled"} {
		lines := app.Logs.Lines(msg)
		if len(lines) != 1 {
			t.Fatalf("%d %s lines, want 1", len(lines), msg)
		}
		if lines[0]["trace_id"] != want {
			t.Fatalf("%s line has trace_id %v, want %s", msg, lines[0]["trace_id"], want)
		}
		if lines[0]["span_id"] == nil {
			t.Fatalf("%s line has no span_id", msg)
		}
	}
	if lines := app.Logs.Lines("rpc_request_handled"); lines[0]["level"] != "ERROR" {
		t.Fatalf("level %v, want ERROR for an internal error", lines[0]["level"])
	}
}

func TestStartupLineHasNoTraceID(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	lines := app.Logs.Lines("http_server_started")
	if len(lines) != 1 {
		t.Fatalf("%d http_server_started lines, want 1", len(lines))
	}
	if _, has := lines[0]["trace_id"]; has {
		t.Fatalf("startup line has trace_id %v", lines[0]["trace_id"])
	}
}

func TestQuerySpansAreChildrenOfTheCallSpan(t *testing.T) {
	t.Parallel()
	app := tracedApp(t)
	call(t, app, probeQuery, "")
	server := waitServerSpan(t, app, probeQuery)
	spans := app.Spans.Eventually(t, "query span under the call", func(all tracetest.SpanStubs) bool {
		for _, s := range all {
			if s.Parent.SpanID() == server.SpanContext.SpanID() && s.SpanKind == trace.SpanKindClient {
				return true
			}
		}
		return false
	})
	for _, s := range spans {
		if s.SpanKind == trace.SpanKindClient && s.SpanContext.TraceID() != server.SpanContext.TraceID() {
			t.Fatalf("query span %s is in trace %s, outside the call's %s", s.Name, s.SpanContext.TraceID(), server.SpanContext.TraceID())
		}
	}
}
