package platform_test

import (
	"log/slog"
	"net/http"
	"testing"
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestAppExitsWhenTheListenerStopsServing(t *testing.T) {
	t.Parallel()
	var server *platform.HTTPServer
	app := fx.New(
		fx.Supply(platform.Config{Addr: "127.0.0.1:0", ShutdownTimeout: time.Second}),
		fx.Provide(
			func() *slog.Logger { return slog.New(slog.DiscardHandler) },
			func() http.Handler { return http.NotFoundHandler() },
			platform.NewHTTPServer,
		),
		fx.Invoke(func(lc fx.Lifecycle, s *platform.HTTPServer) { lc.Append(fx.StartStopHook(s.Start, s.Stop)) }),
		fx.Populate(&server),
		fx.NopLogger,
	)
	if err := app.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = app.Stop(t.Context()) })
	exit := app.Wait()
	if err := platform.CloseListener(server); err != nil {
		t.Fatal(err)
	}
	select {
	case signal := <-exit:
		if signal.ExitCode == 0 {
			t.Fatal("the app shut down as if all were well")
		}
	case <-time.After(5 * time.Second):
		t.Fatal("the app stays up with no listener")
	}
}
