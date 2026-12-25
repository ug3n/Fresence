package catalog_test

import (
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"sync/atomic"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/catalog"
)

func TestHeadOfAReleaseFileDoesNotDownloadIt(t *testing.T) {
	t.Parallel()
	const size = 64 << 20
	var pulled atomic.Int64
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Length", strconv.Itoa(size))
		if r.Method == http.MethodHead {
			return
		}
		chunk := make([]byte, 1<<20)
		for range size / len(chunk) {
			n, err := w.Write(chunk)
			pulled.Add(int64(n))
			if err != nil {
				return
			}
		}
	}))
	t.Cleanup(upstream.Close)
	app := startMirror(t, &fakeGitHub{Server: upstream}, catalog.Tuning{})
	start := time.Now()

	res, err := request(t, http.MethodHead, app.URL+releases+"/latest/download/fresence-android.apk")
	if err != nil {
		t.Fatal(err)
	}
	received, err := io.Copy(io.Discard, res.Body)
	if err != nil {
		t.Fatal(err)
	}
	res.Body.Close()

	if got := pulled.Load(); got > 1<<20 {
		t.Fatalf("a HEAD that returned %d body bytes made the server pull %d MiB from GitHub in %s", received, got>>20, time.Since(start))
	}
	if res.StatusCode != http.StatusOK || res.ContentLength != size {
		t.Fatalf("got %d with length %d, want 200 with the length of the file", res.StatusCode, res.ContentLength)
	}
}
