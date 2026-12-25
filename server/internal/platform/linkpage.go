package platform

import (
	_ "embed"
	"net/http"
)

//go:embed linkpage.html
var linkPage []byte

// The fragment of an invite or device link is a secret: the policy lets the page send nothing anywhere.
const linkPagePolicy = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; " +
	"base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

// JoinPageRoute and LinkPageRoute hand an invite or device link of this server over to the app, which Android App
// Links do only for the hosts its manifest names.
func JoinPageRoute() Route { return linkPageRoute("GET /join") }

func LinkPageRoute() Route { return linkPageRoute("GET /link") }

func linkPageRoute(pattern string) Route {
	return Route{Pattern: pattern, Handler: http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		h := w.Header()
		h.Set("Content-Type", "text/html; charset=utf-8")
		h.Set("Content-Security-Policy", linkPagePolicy)
		h.Set("Referrer-Policy", "no-referrer")
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("Cache-Control", "no-cache")
		_, _ = w.Write(linkPage)
	})}
}
