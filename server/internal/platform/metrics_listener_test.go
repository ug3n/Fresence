package platform_test

import (
	"net/http"
	"testing"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestMetricsAreNotOnTheAPIListener(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(cfg *platform.Config) { cfg.MetricsAddr = "127.0.0.1:0" }
	var metrics *platform.MetricsServer
	app, err := platformtest.Start(t, deps, fx.Populate(&metrics))
	if err != nil {
		t.Fatal(err)
	}

	for url, want := range map[string]int{
		app.URL + "/metrics":                             http.StatusNotFound,
		"http://" + metrics.Addr().String() + "/metrics": http.StatusOK,
	} {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, url, nil)
		if err != nil {
			t.Fatal(err)
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		_ = resp.Body.Close()
		if resp.StatusCode != want {
			t.Errorf("GET %s answered %d, want %d", url, resp.StatusCode, want)
		}
	}
}
