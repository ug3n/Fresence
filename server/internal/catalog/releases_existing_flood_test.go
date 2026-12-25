package catalog_test

import (
	"net/http"
	"testing"

	"github.com/ug3n/Fresence/server/internal/catalog"
)

func TestAFloodForAnExistingFileStopsBeforeGitHub(t *testing.T) {
	t.Parallel()
	const calls, allowed = 300, 100
	for _, method := range []string{http.MethodHead, http.MethodGet} {
		t.Run(method, func(t *testing.T) {
			t.Parallel()
			github := newFakeGitHub(t)
			app := startMirror(t, github, catalog.Tuning{})
			refused := 0

			for range calls {
				res, err := request(t, method, app.URL+releases+"/latest/download/fresence-android.apk")
				if err != nil {
					t.Fatal(err)
				}
				_ = res.Body.Close()
				if res.StatusCode == http.StatusTooManyRequests {
					refused++
				}
			}

			if got := github.requests.Load(); got > allowed || refused == 0 {
				t.Fatalf("%d calls for one file from one address made %d requests to GitHub, %d refused", calls, got, refused)
			}
		})
	}
}
