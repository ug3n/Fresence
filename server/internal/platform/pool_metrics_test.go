package platform_test

import (
	"io"
	"net/http"
	"strconv"
	"strings"
	"testing"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func scrapeValue(t *testing.T, base, name string) float64 {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, base+"/metrics", nil)
	if err != nil {
		t.Fatal(err)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	for line := range strings.SplitSeq(string(body), "\n") {
		if rest, ok := strings.CutPrefix(line, name+" "); ok {
			v, err := strconv.ParseFloat(rest, 64)
			if err != nil {
				t.Fatal(err)
			}
			return v
		}
	}
	t.Fatalf("%s is not exported", name)
	return 0
}

func TestPoolSizeComesFromConfigAndUseIsExported(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) { c.DBMaxConns = 7 }
	var pool *pgxpool.Pool
	app, err := platformtest.Start(t, deps, fx.Populate(&pool))
	if err != nil {
		t.Fatal(err)
	}
	if got := scrapeValue(t, app.MetricsURL, "fresence_db_pool_max"); got != 7 {
		t.Fatalf("pool max %v, want 7", got)
	}
	for range 3 {
		conn, err := pool.Acquire(t.Context())
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(conn.Release)
	}
	if got := scrapeValue(t, app.MetricsURL, "fresence_db_pool_acquired"); got < 3 || got > 7 {
		t.Fatalf("acquired %v with 3 connections held, want 3 plus what the app itself holds", got)
	}
	if got := scrapeValue(t, app.MetricsURL, "fresence_db_pool_acquires_total"); got < 3 {
		t.Fatalf("acquires %v, want at least 3", got)
	}
	if got := scrapeValue(t, app.MetricsURL, "fresence_db_pool_wait_seconds_total"); got < 0 {
		t.Fatalf("wait total %v, want a counter", got)
	}
}
