package platform

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connecthttp"
	"github.com/prometheus/client_golang/prometheus"
	"google.golang.org/protobuf/types/known/emptypb"

	optionsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/options/v1"
)

func TestRPCDurationLeavesOutASlowRequestBody(t *testing.T) {
	t.Parallel()
	const stall = 600 * time.Millisecond
	registry := prometheus.NewRegistry()
	spec := connect.Spec{
		StreamType: connect.StreamTypeUnary,
		Schema:     fixtureService(t, []fixtureMethod{{name: "Call", access: optionsv1.Access_ACCESS_PUBLIC}}).Methods().Get(0),
		Procedure:  "/fixture.v1.Fixture/Call",
	}
	server := NewRPCServer([]RPCRegistration{func(s *connect.Server) {
		s.Register(connect.Method{Spec: spec, Handler: func(_ context.Context, _ connect.Spec, stream connect.ServerStream) error {
			if err := stream.Receive(&emptypb.Empty{}); err != nil {
				return err
			}
			return stream.Send(&emptypb.Empty{})
		}})
	}}, MetricsInterceptor(registry))
	mux := http.NewServeMux()
	connecthttp.Mount(mux, server)
	listener := httptest.NewServer(mux)
	t.Cleanup(listener.Close)

	body, feed := io.Pipe()
	go func() {
		time.Sleep(stall)
		_, err := feed.Write([]byte("{}"))
		feed.CloseWithError(err)
	}()
	request, err := http.NewRequestWithContext(t.Context(), http.MethodPost, listener.URL+spec.Procedure, body)
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Content-Type", "application/json")
	response, err := http.DefaultClient.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	if err := response.Body.Close(); err != nil || response.StatusCode != http.StatusOK {
		t.Fatalf("status %d, close: %v", response.StatusCode, err)
	}

	families, err := registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	for _, family := range families {
		if family.GetName() != "fresence_rpc_duration_seconds" {
			continue
		}
		histogram := family.GetMetric()[0].GetHistogram()
		if got := time.Duration(histogram.GetSampleSum() * float64(time.Second)); histogram.GetSampleCount() != 1 || got >= stall/2 {
			t.Errorf("%d calls took %s, want one without the %s its body was late", histogram.GetSampleCount(), got, stall)
		}
		return
	}
	t.Error("no duration was observed")
}
