package health_test

import (
	"testing"
	"time"

	healthv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1/healthv1connect"
	"github.com/ug3n/Fresence/server/internal/health"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const bound = 1500 * time.Millisecond

func check(t *testing.T, app *platformtest.TestApp) healthv1.CheckResponse_Status {
	t.Helper()
	res, err := healthv1connect.NewHealthServiceClient(app.Client).Check(t.Context(), &healthv1.CheckRequest{})
	if err != nil {
		t.Fatal(err)
	}
	return res.GetStatus()
}

func expect(t *testing.T, app *platformtest.TestApp, want healthv1.CheckResponse_Status) {
	t.Helper()
	start := time.Now()
	if got := check(t, app); got != want {
		t.Fatalf("got %v, want %v", got, want)
	}
	if took := time.Since(start); took > bound {
		t.Fatalf("check took %s, want under %s", took, bound)
	}
}

func TestServingWithoutTokenWhenAllUp(t *testing.T) {
	t.Parallel()
	expect(t, platformtest.App(t, health.Module), healthv1.CheckResponse_STATUS_SERVING)
}

func TestNotServingWhenDatabaseDown(t *testing.T) {
	t.Parallel()
	app := platformtest.App(t, health.Module)
	app.DB.Down()
	expect(t, app, healthv1.CheckResponse_STATUS_NOT_SERVING)
}

func TestNotServingWhenBusDown(t *testing.T) {
	t.Parallel()
	app := platformtest.App(t, health.Module)
	app.Bus.Down()
	expect(t, app, healthv1.CheckResponse_STATUS_NOT_SERVING)
}

func TestHangingDependencyAnswersWithinBound(t *testing.T) {
	t.Parallel()
	for _, name := range []string{"database", "bus"} {
		app := platformtest.App(t, health.Module)
		proxy := map[string]*platformtest.Proxy{"database": app.DB, "bus": app.Bus}[name]
		proxy.Hang()
		start := time.Now()
		if got := check(t, app); got != healthv1.CheckResponse_STATUS_NOT_SERVING {
			t.Errorf("%s hangs: got %v, want not serving", name, got)
		}
		if took := time.Since(start); took > bound {
			t.Errorf("%s hangs: check took %s, want under %s", name, took, bound)
		}
		proxy.Up()
	}
}

func TestRecoversWithoutRestart(t *testing.T) {
	t.Parallel()
	app := platformtest.App(t, health.Module)
	app.DB.Down()
	app.Bus.Down()
	expect(t, app, healthv1.CheckResponse_STATUS_NOT_SERVING)
	app.DB.Up()
	app.Bus.Up()
	platformtest.Eventually(t, "serving after the dependencies came back", func() bool {
		return check(t, app) == healthv1.CheckResponse_STATUS_SERVING
	})
}
