package platform_test

import (
	"io"
	"net/http"
	"regexp"
	"strings"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

var remoteResource = regexp.MustCompile(`src=|url\(|@import|fetch\(|XMLHttpRequest|sendBeacon|<link[^>]+href="(https?:)?//`)

func TestJoinServesAPageThatHandsTheInviteToTheApp(t *testing.T) {
	t.Parallel()
	assertLinkPage(t, "/join")
}

func TestLinkServesAPageThatHandsTheDeviceCodeToTheApp(t *testing.T) {
	t.Parallel()
	assertLinkPage(t, "/link")
}

func assertLinkPage(t *testing.T, path string) {
	t.Helper()
	app := platformtest.App(t)
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, app.URL+path, nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	body, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}

	if res.StatusCode != http.StatusOK || res.Header.Get("Content-Type") != "text/html; charset=utf-8" {
		t.Fatalf("got %d %q, want an HTML page", res.StatusCode, res.Header.Get("Content-Type"))
	}
	if policy := res.Header.Get("Content-Security-Policy"); !strings.HasPrefix(policy, "default-src 'none';") {
		t.Errorf("policy %q lets the page reach the network", policy)
	}
	page := string(body)
	// A self-hosted server mirrors no releases, so the downloads go to GitHub.
	for _, want := range []string{"fresence://", "Open in Fresence", "Copy link", `href="https://github.com/ug3n/Fresence/releases/latest/download/fresence-android.apk"`} {
		if !strings.Contains(page, want) {
			t.Errorf("page misses %q", want)
		}
	}
	if found := remoteResource.FindString(page); found != "" {
		t.Errorf("page is not self-contained: %q", found)
	}
	if strings.Contains(page, "fresence.ug3n.com") {
		t.Error("page names the hosted origin, it must use its own")
	}
}
