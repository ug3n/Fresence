package catalog_test

import (
	"bytes"
	"io"
	"net/http"
	"net/http/httptest"
	"strconv"
	"sync/atomic"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	releases = "/ug3n/Fresence/releases"
	// formerReleases is the path clients installed before the owner was renamed ask for.
	formerReleases = "/Berupor/Fresence/releases"
	chunkBytes     = 1 << 20
	bigChunks      = 64
)

type fakeGitHub struct {
	*httptest.Server
	requests atomic.Int32
	// active counts fresence-flood.bin responses still being written.
	active atomic.Int32
	// released lets the big asset continue after its first chunk.
	released chan struct{}
}

func cutAfterAHundredBytes(w http.ResponseWriter) {
	_, _ = w.Write(bytes.Repeat([]byte{1}, 100))
	w.(http.Flusher).Flush()                   //nolint:forcetypeassert // httptest responses flush
	conn, _, err := w.(http.Hijacker).Hijack() //nolint:forcetypeassert // httptest responses hijack
	if err == nil {
		_ = conn.Close()
	}
}

func newFakeGitHub(t *testing.T) *fakeGitHub {
	t.Helper()
	g := &fakeGitHub{released: make(chan struct{})}
	mux := http.NewServeMux()
	asset := func(w http.ResponseWriter, r *http.Request) {
		g.requests.Add(1)
		switch r.PathValue("asset") {
		case "fresence-android.apk":
			_, _ = w.Write([]byte("apk bytes of " + r.URL.Path))
		case "fresence-big.bin":
			w.Header().Set("Content-Length", strconv.Itoa(chunkBytes*bigChunks))
			chunk := bytes.Repeat([]byte{7}, chunkBytes)
			_, _ = w.Write(chunk)
			w.(http.Flusher).Flush() //nolint:forcetypeassert // httptest responses flush
			select {
			case <-g.released:
			case <-r.Context().Done():
				return
			}
			for range bigChunks - 1 {
				_, _ = w.Write(chunk)
			}
		case "fresence-flood.bin":
			g.active.Add(1)
			defer g.active.Add(-1)
			w.Header().Set("Content-Length", strconv.Itoa(chunkBytes*bigChunks))
			chunk := bytes.Repeat([]byte{7}, chunkBytes)
			for range bigChunks {
				if _, err := w.Write(chunk); err != nil || r.Context().Err() != nil {
					return
				}
			}
		case "fresence-cut.bin":
			w.Header().Set("Content-Length", "1000")
			cutAfterAHundredBytes(w)
		case "fresence-cut-chunked.bin":
			cutAfterAHundredBytes(w)
		case "fresence-broken.bin":
			w.WriteHeader(http.StatusInternalServerError)
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}
	mux.HandleFunc("GET "+releases+"/latest/download/{asset}", asset)
	mux.HandleFunc("GET "+releases+"/download/{tag}/{asset}", asset)
	mux.HandleFunc(releases+"/latest", func(w http.ResponseWriter, r *http.Request) {
		g.requests.Add(1)
		http.Redirect(w, r, "https://github.example"+releases+"/tag/v1.2.3", http.StatusFound)
	})
	g.Server = httptest.NewServer(mux)
	t.Cleanup(g.Close)
	return g
}

func withGitHub(g *fakeGitHub) func(*platform.Config) {
	return func(c *platform.Config) { c.GitHubURL = g.URL }
}

var noFollow = &http.Client{Transport: http.DefaultClient.Transport, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

func get(t *testing.T, client *http.Client, url string) *http.Response {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, url, nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { res.Body.Close() })
	return res
}

func TestLatestOfTheFormerOwnerNeverLeadsToItsGitHubName(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	for prefix, want := range map[string]string{
		releases:       "https://github.example" + releases + "/tag/v1.2.3",
		formerReleases: formerReleases + "/tag/v1.2.3",
	} {
		res := get(t, noFollow, w.first.app.URL+prefix+"/latest")

		if res.StatusCode != http.StatusFound || res.Header.Get("Location") != want {
			t.Errorf("%s: got %d to %q", prefix, res.StatusCode, res.Header.Get("Location"))
		}
	}
}

func TestSelfUpdateDownloadsAnAssetThroughOurHost(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	for _, prefix := range []string{releases, formerReleases} {
		for _, path := range []string{"/latest/download/fresence-android.apk", "/download/v1.2.3/fresence-android.apk"} {
			res := get(t, http.DefaultClient, w.first.app.URL+prefix+path)
			body, err := io.ReadAll(res.Body)
			if err != nil {
				t.Fatal(err)
			}
			want := "apk bytes of " + releases + path
			if res.StatusCode != http.StatusOK || string(body) != want || res.ContentLength != int64(len(want)) {
				t.Fatalf("%s%s: got %d %q with length %d, want %q", prefix, path, res.StatusCode, body, res.ContentLength, want)
			}
			if res.Header.Get("Content-Disposition") != `attachment; filename="fresence-android.apk"` {
				t.Fatalf("%s%s: disposition %q", prefix, path, res.Header.Get("Content-Disposition"))
			}
		}
	}
}

func TestMirrorNeedsNoToken(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	res := get(t, http.DefaultClient, w.first.app.URL+releases+"/latest/download/fresence-android.apk")

	if res.StatusCode != http.StatusOK {
		t.Fatalf("got %d without a token", res.StatusCode)
	}
}

func TestClientBelowTheMinimumStillDownloadsTheUpdate(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, func(c *platform.Config) {
		withGitHub(github)(c)
		c.MinClient = map[string]platform.Version{"android": {Minor: 30}}
	})

	for _, path := range []string{"/latest", "/latest/download/fresence-android.apk", "/download/v1.2.3/fresence-android.apk"} {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, w.first.app.URL+formerReleases+path, nil)
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set(platform.ClientHeader, "android/0.29.0")
		res, err := noFollow.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		if res.StatusCode != http.StatusOK && res.StatusCode != http.StatusFound {
			t.Errorf("%s: got %d for a client below the minimum", path, res.StatusCode)
		}
	}
}

func TestLargeAssetStreamsWithoutBuffering(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	res := get(t, http.DefaultClient, w.first.app.URL+releases+"/latest/download/fresence-big.bin")
	first := make([]byte, 1024)
	if _, err := io.ReadFull(res.Body, first); err != nil {
		t.Fatal(err)
	}
	close(github.released)
	rest, err := io.Copy(io.Discard, res.Body)

	if err != nil || rest != chunkBytes*bigChunks-int64(len(first)) {
		t.Fatalf("read %d more bytes (%v)", rest, err)
	}
	if res.ContentLength != chunkBytes*bigChunks {
		t.Fatalf("length %d", res.ContentLength)
	}
}

func TestGitHubErrorIsBadGateway(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	res := get(t, http.DefaultClient, w.first.app.URL+releases+"/latest/download/fresence-broken.bin")

	if res.StatusCode != http.StatusBadGateway {
		t.Fatalf("got %d", res.StatusCode)
	}
	lines := w.first.app.Logs.Lines("catalog_release_upstream_failed")
	if len(lines) != 1 || lines[0]["level"] != "WARN" {
		t.Fatalf("want one warning log line, got %v", lines)
	}
}

func TestGitHubUnreachableIsBadGateway(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))
	github.Close()

	asset := get(t, http.DefaultClient, w.first.app.URL+releases+"/latest/download/fresence-android.apk")
	latest := get(t, noFollow, w.first.app.URL+releases+"/latest")

	if asset.StatusCode != http.StatusBadGateway || latest.StatusCode != http.StatusBadGateway {
		t.Fatalf("asset %d, latest %d", asset.StatusCode, latest.StatusCode)
	}
}

func TestUnknownAssetIsNotFound(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	res := get(t, http.DefaultClient, w.first.app.URL+releases+"/download/v1.2.3/fresence-missing.bin")

	if res.StatusCode != http.StatusNotFound {
		t.Fatalf("got %d", res.StatusCode)
	}
}

func TestMalformedTagOrAssetNeverReachesGitHub(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, withGitHub(github))

	for _, path := range []string{"/download/main/fresence-android.apk", "/download/v1.2.3/.hidden", "/latest/download/..%2Fsecret"} {
		res := get(t, http.DefaultClient, w.first.app.URL+releases+path)
		if res.StatusCode != http.StatusNotFound {
			t.Fatalf("%s: got %d", path, res.StatusCode)
		}
	}
	if n := github.requests.Load(); n != 0 {
		t.Fatalf("GitHub was called %d times", n)
	}
}

func TestInterruptedDownloadIsNotPresentedAsComplete(t *testing.T) {
	t.Parallel()
	for _, asset := range []string{"fresence-cut.bin", "fresence-cut-chunked.bin"} {
		t.Run(asset, func(t *testing.T) {
			t.Parallel()
			github := newFakeGitHub(t)
			w := newWorld(t, withGitHub(github))

			req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, w.first.app.URL+releases+"/latest/download/"+asset, nil)
			if err != nil {
				t.Fatal(err)
			}
			res, err := http.DefaultClient.Do(req)
			if err == nil {
				defer res.Body.Close()
				var body []byte
				body, err = io.ReadAll(res.Body)
				if len(body) >= 1000 {
					t.Fatalf("a truncated asset arrived with %d bytes", len(body))
				}
			}
			if err == nil {
				t.Fatal("a truncated asset was presented as complete")
			}
			platformtest.Eventually(t, "the stream failure is logged", func() bool {
				return len(w.first.app.Logs.Lines("catalog_release_stream_failed")) == 1
			})
		})
	}
}
