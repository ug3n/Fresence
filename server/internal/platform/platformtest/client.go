package platformtest

import "net/http"

// httptest.Server.Close closes the idle connections of http.DefaultTransport, which cuts the requests of tests running
// beside it, so the shared test client has a transport of its own.
func init() {
	if shared, ok := http.DefaultTransport.(*http.Transport); ok {
		http.DefaultClient.Transport = shared.Clone()
	}
}
