package catalog_test

import (
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"strconv"
	"sync/atomic"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func behindProxy(github string) func(*platform.Config) {
	return func(c *platform.Config) {
		c.GitHubURL = github
		c.TrustedProxies = []netip.Prefix{netip.MustParsePrefix("127.0.0.0/8")}
	}
}

func TestLatestIsAskedAgainAfterFiveMinutesAndSurvivesAFailingGitHub(t *testing.T) {
	t.Parallel()
	var asked atomic.Int32
	var tag atomic.Value
	tag.Store("v1.0.0")
	github := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		asked.Add(1)
		if tag.Load() == "" {
			w.WriteHeader(http.StatusInternalServerError)
			return
		}
		http.Redirect(w, r, "https://github.example"+releases+"/tag/"+tag.Load().(string), http.StatusFound) //nolint:forcetypeassert // only strings are stored
	}))
	t.Cleanup(github.Close)
	w := newWorld(t, behindProxy(github.URL))
	latest := func(want string, requests int32) {
		t.Helper()
		res := get(t, noFollow, w.first.app.URL+releases+"/latest")
		if got := res.Header.Get("Location"); res.StatusCode != http.StatusFound || got != "https://github.example"+releases+"/tag/"+want {
			t.Fatalf("got %d to %q, want the tag %s", res.StatusCode, got, want)
		}
		if got := asked.Load(); got != requests {
			t.Fatalf("GitHub was asked %d times, want %d", got, requests)
		}
	}

	latest("v1.0.0", 1)
	tag.Store("v2.0.0")
	latest("v1.0.0", 1)
	w.clock.Advance(5 * time.Minute)
	latest("v2.0.0", 2)
	tag.Store("")
	w.clock.Advance(5 * time.Minute)
	latest("v2.0.0", 3)
	latest("v2.0.0", 3)
	tag.Store("v3.0.0")
	w.clock.Advance(30 * time.Second)
	latest("v3.0.0", 4)
}

func TestAFilePublishedAfterAMissIsFoundWithinTwoMinutes(t *testing.T) {
	t.Parallel()
	var published atomic.Bool
	var asked atomic.Int32
	github := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		asked.Add(1)
		if !published.Load() {
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	t.Cleanup(github.Close)
	w := newWorld(t, behindProxy(github.URL))
	status := func() int {
		return get(t, http.DefaultClient, w.first.app.URL+releases+"/download/v1.2.3/fresence-android.apk").StatusCode
	}

	before := status()
	published.Store(true)
	held := status()
	w.clock.Advance(2 * time.Minute)
	after := status()

	if before != http.StatusNotFound || held != http.StatusNotFound || after != http.StatusOK || asked.Load() != 2 {
		t.Fatalf("got %d, %d, %d with %d requests to GitHub, want 404, 404, 200 with 2", before, held, after, asked.Load())
	}
}

func TestANetworkThatKeepsAskingForMissingVersionsStopsReachingGitHub(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, behindProxy(github.URL))
	var last int

	for i := range 100 {
		last = get(t, http.DefaultClient, w.first.app.URL+releases+"/download/v0.0."+strconv.Itoa(i)+"/fresence-none.bin").StatusCode
	}

	if got := github.requests.Load(); got > 20 || last != http.StatusTooManyRequests {
		t.Fatalf("100 missing versions made %d requests to GitHub and ended with %d", got, last)
	}
}

func TestMirrorHoldsACeilingOfDownloadsForAllNetworksTogether(t *testing.T) {
	t.Parallel()
	github := newFakeGitHub(t)
	w := newWorld(t, behindProxy(github.URL))
	u, err := url.Parse(w.first.app.URL)
	if err != nil {
		t.Fatal(err)
	}
	ask := func(client int) string {
		t.Helper()
		conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", u.Host)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { conn.Close() })
		request := "GET " + releases + "/latest/download/fresence-flood.bin HTTP/1.1\r\nHost: " + u.Host +
			"\r\nX-Forwarded-For: 203.0.113." + strconv.Itoa(client) + "\r\n\r\n"
		if _, err := conn.Write([]byte(request)); err != nil {
			t.Fatal(err)
		}
		if err := conn.SetReadDeadline(time.Now().Add(10 * time.Second)); err != nil {
			t.Fatal(err)
		}
		status := make([]byte, len("HTTP/1.1 200"))
		if _, err := conn.Read(status); err != nil {
			t.Fatal(err)
		}
		return string(status)
	}

	for client := range 64 {
		if got := ask(client); got != "HTTP/1.1 200" {
			t.Fatalf("download %d got %q", client, got)
		}
	}

	if got := ask(64); got != "HTTP/1.1 429" {
		t.Fatalf("the 65th download got %q, want 429", got)
	}
}
