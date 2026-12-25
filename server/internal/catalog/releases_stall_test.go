package catalog_test

import (
	"net"
	"net/http"
	"net/url"
	"testing"
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/catalog"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func startMirror(t *testing.T, github *fakeGitHub, tuning catalog.Tuning) *platformtest.TestApp {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) { c.GitHubURL = github.URL }
	app, err := platformtest.Start(t, deps, identity.Module, catalog.Module,
		fx.Provide(func(d identity.DeviceDirectory) catalog.Devices { return d }), fx.Supply(&tuning))
	if err != nil {
		t.Fatal(err)
	}
	return app
}

// stalledDownload asks for the flood asset, reads the start of the response and then reads nothing more.
func stalledDownload(t *testing.T, app *platformtest.TestApp) net.Conn {
	t.Helper()
	u, err := url.Parse(app.URL)
	if err != nil {
		t.Fatal(err)
	}
	conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", u.Host)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close() })
	if _, err := conn.Write([]byte("GET " + releases + "/latest/download/fresence-flood.bin HTTP/1.1\r\nHost: " + u.Host + "\r\n\r\n")); err != nil {
		t.Fatal(err)
	}
	if err := conn.SetReadDeadline(time.Now().Add(10 * time.Second)); err != nil {
		t.Fatal(err)
	}
	if _, err := conn.Read(make([]byte, 100)); err != nil {
		t.Fatal(err)
	}
	return conn
}

func TestClientThatStopsReadingFreesTheUpstreamConnection(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	app := startMirror(t, github, catalog.Tuning{WriteStall: 300 * time.Millisecond})

	stalledDownload(t, app)

	platformtest.Eventually(t, "the stalled download is dropped", func() bool {
		return len(app.Logs.Lines("catalog_release_client_stalled")) == 1
	})
	platformtest.Eventually(t, "the upstream connection is released", func() bool { return github.active.Load() == 0 })
}

func TestMirrorHoldsAFewDownloadsPerNetwork(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	app := startMirror(t, github, catalog.Tuning{})
	conns := make([]net.Conn, 0, 4)
	for range 4 {
		conns = append(conns, stalledDownload(t, app))
	}

	res := get(t, http.DefaultClient, app.URL+releases+"/latest/download/fresence-android.apk")

	if res.StatusCode != http.StatusTooManyRequests || res.Header.Get("Retry-After") == "" {
		t.Fatalf("got %d with Retry-After %q beside four stalled downloads, want 429 with a delay", res.StatusCode, res.Header.Get("Retry-After"))
	}
	conns[0].Close()
	platformtest.Eventually(t, "a slot frees when a client leaves", func() bool {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, app.URL+releases+"/latest/download/fresence-android.apk", nil)
		if err != nil {
			t.Fatal(err)
		}
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			return false
		}
		defer res.Body.Close()
		return res.StatusCode == http.StatusOK
	})
}
