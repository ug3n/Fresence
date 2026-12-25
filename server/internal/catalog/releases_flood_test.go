package catalog_test

import (
	"net/http"
	"net/http/httptest"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/catalog"
)

const latestFlood = 300

func flood(t *testing.T, n int, send func(i int) (*http.Response, error)) map[int]int {
	t.Helper()
	var (
		mu    sync.Mutex
		wg    sync.WaitGroup
		codes = map[int]int{}
	)
	for i := range n {
		wg.Go(func() {
			res, err := send(i)
			code := 0
			if err == nil {
				code = res.StatusCode
				res.Body.Close()
			}
			mu.Lock()
			defer mu.Unlock()
			codes[code]++
		})
	}
	wg.Wait()
	return codes
}

func request(t *testing.T, method, url string) (*http.Response, error) {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), method, url, nil)
	if err != nil {
		return nil, err
	}
	return noFollow.Do(req)
}

func TestFloodOfLatestReachesGitHubOnlyAFewTimes(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	app := startMirror(t, github, catalog.Tuning{})

	codes := flood(t, latestFlood, func(int) (*http.Response, error) {
		return request(t, http.MethodGet, app.URL+releases+"/latest")
	})

	if got := github.requests.Load(); got > 10 {
		t.Fatalf("%d calls of /latest from one address made %d requests to GitHub (answers %v)", latestFlood, got, codes)
	}
}

func TestLatestCallsDoNotPileUpWhileGitHubHangs(t *testing.T) {
	t.Parallel()
	var waiting, peak atomic.Int32
	hung := httptest.NewServer(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		if n := waiting.Add(1); n > peak.Load() {
			peak.Store(n)
		}
		defer waiting.Add(-1)
		select {
		case <-r.Context().Done():
		case <-time.After(2 * time.Second):
		}
	}))
	t.Cleanup(hung.Close)
	app := startMirror(t, &fakeGitHub{Server: hung}, catalog.Tuning{})

	flood(t, latestFlood, func(int) (*http.Response, error) {
		return request(t, http.MethodGet, app.URL+releases+"/latest")
	})

	if got := peak.Load(); got > 10 {
		t.Fatalf("%d connections to a hung GitHub held at once for one address", got)
	}
}

func TestFloodOfUnknownAssetNamesReachesGitHubOnlyAFewTimes(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	app := startMirror(t, github, catalog.Tuning{})

	for _, name := range []string{"no-such-file.apk", "fresence-no-such-file.apk"} {
		start := time.Now()
		before := github.requests.Load()
		for range latestFlood {
			res, err := request(t, http.MethodGet, app.URL+releases+"/latest/download/"+name)
			if err != nil {
				t.Fatal(err)
			}
			res.Body.Close()
		}
		if got := github.requests.Load() - before; got > 10 {
			t.Fatalf("%d calls for the missing %s, one after another in %s, made %d requests to GitHub", latestFlood, name, time.Since(start), got)
		}
	}
}
