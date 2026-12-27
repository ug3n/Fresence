package platform_test

import (
	"encoding/json"
	"net/http"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestAProtocolTwoClientIsToldToUpdateInsteadOfNotFound(t *testing.T) {
	t.Parallel()
	app, err := platformtest.Start(t, platformtest.NewDeps(t))
	if err != nil {
		t.Fatal(err)
	}
	for _, call := range []struct{ method, path string }{
		{http.MethodPost, "/auth/challenge"},
		{http.MethodGet, "/accounts/aa/devices"},
		{http.MethodGet, "/ws"},
	} {
		req, err := http.NewRequestWithContext(t.Context(), call.method, app.URL+call.path, nil)
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Fresence-Protocol", "2")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		var body struct {
			Code string `json:"code"`
		}
		decodeErr := json.NewDecoder(resp.Body).Decode(&body)
		resp.Body.Close()
		if resp.StatusCode != http.StatusUpgradeRequired || body.Code != "protocol_version_unsupported" {
			t.Errorf("%s %s: status %d code %q (%v), want 426 protocol_version_unsupported", call.method, call.path, resp.StatusCode, body.Code, decodeErr)
		}
		if got := resp.Header.Get("Fresence-Protocol"); got != "3" {
			t.Errorf("%s %s: Fresence-Protocol %q, want 3", call.method, call.path, got)
		}
	}
}
