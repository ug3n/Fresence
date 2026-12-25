package infrastructure

import (
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
)

func TestStalledUpstreamBodyFailsAfterTheIdleTimeout(t *testing.T) {
	t.Parallel()
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("first bytes"))
		w.(http.Flusher).Flush() //nolint:forcetypeassert // httptest responses flush
		<-r.Context().Done()
	}))
	t.Cleanup(upstream.Close)
	g := NewGitHub(upstream.URL)
	g.idle = 200 * time.Millisecond

	asset, err := g.Asset(t.Context(), "v1.2.3", "app.apk", false)
	if err != nil {
		t.Fatal(err)
	}
	defer asset.Body.Close()
	start := time.Now()
	body, err := io.ReadAll(asset.Body)

	if string(body) != "first bytes" || !errors.Is(err, application.ErrUpstream) {
		t.Fatalf("read %q with error %v, want the first bytes and an upstream error", body, err)
	}
	if elapsed := time.Since(start); elapsed > 5*time.Second {
		t.Fatalf("the stalled read took %s", elapsed)
	}
}

func TestSlowButSteadyUpstreamBodyIsNotCut(t *testing.T) {
	t.Parallel()
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		for range 5 {
			_, _ = w.Write([]byte("x"))
			w.(http.Flusher).Flush() //nolint:forcetypeassert // httptest responses flush
			time.Sleep(100 * time.Millisecond)
		}
	}))
	t.Cleanup(upstream.Close)
	g := NewGitHub(upstream.URL)
	g.idle = 400 * time.Millisecond

	asset, err := g.Asset(t.Context(), "v1.2.3", "app.apk", false)
	if err != nil {
		t.Fatal(err)
	}
	defer asset.Body.Close()
	body, err := io.ReadAll(asset.Body)

	if err != nil || string(body) != "xxxxx" {
		t.Fatalf("read %q with error %v", body, err)
	}
}
