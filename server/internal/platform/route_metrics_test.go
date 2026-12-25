package platform_test

import (
	"net/http"
	"strings"
	"testing"

	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const probeRoutePattern = "GET /probe/{outcome}"

func probeRoute() fx.Option {
	return platform.ProvideRoute(func() platform.Route {
		return platform.Route{Pattern: probeRoutePattern, Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			switch r.PathValue("outcome") {
			case "missing":
				http.NotFound(w, r)
			case "broken":
				http.Error(w, "internal error", http.StatusInternalServerError)
			case "panic":
				panic("boom")
			default:
				_, _ = w.Write([]byte("ok"))
			}
		})}
	})
}

func seriesOf(t *testing.T, registry *prometheus.Registry, name string) map[string]float64 {
	t.Helper()
	families, err := registry.Gather()
	if err != nil {
		t.Fatal(err)
	}
	series := map[string]float64{}
	for _, f := range families {
		if f.GetName() != name {
			continue
		}
		for _, m := range f.GetMetric() {
			key := strings.Builder{}
			for _, l := range m.GetLabel() {
				key.WriteString(l.GetValue() + ";")
			}
			series[key.String()] = m.GetCounter().GetValue() + float64(m.GetHistogram().GetSampleCount())
		}
	}
	return series
}

func TestRawRoutesAreCountedAndTimedByPatternAndStatusClass(t *testing.T) {
	t.Parallel()
	var registry *prometheus.Registry
	app := platformtest.App(t, probeRoute(), fx.Populate(&registry))
	// A reused connection that a panic drops makes the transport send the GET again.
	client := &http.Client{Transport: &http.Transport{DisableKeepAlives: true}}

	for _, path := range []string{"/probe/fine", "/probe/fine", "/probe/missing", "/probe/broken", "/probe/panic"} {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, app.URL+path, nil)
		if err != nil {
			t.Fatal(err)
		}
		// A panicking handler drops the connection, so the error is expected there.
		if resp, err := client.Do(req); err == nil {
			_ = resp.Body.Close()
		}
	}

	platformtest.Eventually(t, "five timed requests", func() bool {
		return seriesOf(t, registry, "fresence_http_request_duration_seconds")[probeRoutePattern+";"] == 5
	})
	requests := seriesOf(t, registry, "fresence_http_requests_total")
	for status, want := range map[string]float64{"2xx": 2, "4xx": 1, "5xx": 2} {
		if got := requests[probeRoutePattern+";"+status+";"]; got != want {
			t.Errorf("%v requests of class %s, want %v", got, status, want)
		}
	}
}
