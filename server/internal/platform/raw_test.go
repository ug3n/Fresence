package platform

import (
	"context"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRawRouteAuthentication(t *testing.T) {
	t.Parallel()
	auth := fakeAuthenticator{"good": {Account: "aa", Device: "dd"}}
	guard := NewRawGuard(Config{MinClient: map[string]Version{"android": {Major: 0, Minor: 30}}}, auth, slog.New(slog.DiscardHandler))
	var seen Principal
	route := httptest.NewServer(guard.Authenticated(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		seen, _ = PrincipalFrom(r.Context())
		w.WriteHeader(http.StatusNoContent)
	})))
	t.Cleanup(route.Close)

	for _, tc := range []struct {
		name          string
		authorization string
		client        string
		want          int
	}{
		{"no token", "", "", http.StatusUnauthorized},
		{"unknown token", "Bearer other", "", http.StatusUnauthorized},
		{"not a bearer", "Basic good", "", http.StatusUnauthorized},
		{"store down", "Bearer broken-store", "", http.StatusServiceUnavailable},
		{"valid token", "Bearer good", "", http.StatusNoContent},
		{"client below the minimum", "Bearer good", "android/0.29.0", http.StatusUpgradeRequired},
		{"malformed client header", "Bearer good", "android", http.StatusBadRequest},
		{"client at the minimum", "Bearer good", "android/0.30.0", http.StatusNoContent},
		{"header over 64 bytes", "Bearer good", "android/0.31.0-" + strings.Repeat("x", 64), http.StatusBadRequest},
	} {
		seen = Principal{}
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, route.URL, nil)
		if err != nil {
			t.Fatal(err)
		}
		if tc.authorization != "" {
			req.Header.Set("Authorization", tc.authorization)
		}
		if tc.client != "" {
			req.Header.Set(ClientHeader, tc.client)
		}
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		_ = res.Body.Close()
		if res.StatusCode != tc.want {
			t.Errorf("%s: got %d, want %d", tc.name, res.StatusCode, tc.want)
		}
		if tc.want == http.StatusNoContent && seen != (Principal{Account: "aa", Device: "dd"}) {
			t.Errorf("%s: handler saw principal %+v", tc.name, seen)
		}
		if tc.want != http.StatusNoContent && seen != (Principal{}) {
			t.Errorf("%s: handler ran for a refused request", tc.name)
		}
	}
}

func TestRawRouteWithoutAuthenticatorRejects(t *testing.T) {
	t.Parallel()
	guard := NewRawGuard(Config{}, nil, slog.New(slog.DiscardHandler))
	rec := httptest.NewRecorder()
	req := httptest.NewRequestWithContext(t.Context(), http.MethodGet, "/", nil)
	req.Header.Set("Authorization", "Bearer good")
	guard.Authenticated(http.NotFoundHandler()).ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("got %d, want 401", rec.Code)
	}
}

func TestClientGoneDuringAuthenticationIsNotAServerFault(t *testing.T) {
	t.Parallel()
	guard := NewRawGuard(Config{}, fakeAuthenticator{}, slog.New(slog.DiscardHandler))
	ctx, cancel := context.WithCancel(t.Context())
	cancel()
	rec := httptest.NewRecorder()
	req := httptest.NewRequestWithContext(ctx, http.MethodGet, "/", nil)
	req.Header.Set("Authorization", "Bearer broken-store")
	guard.Authenticated(http.NotFoundHandler()).ServeHTTP(rec, req)
	if rec.Code != 499 {
		t.Fatalf("got %d, want 499", rec.Code)
	}
}

func TestOpenRawRouteOnlyGatesVersion(t *testing.T) {
	t.Parallel()
	guard := NewRawGuard(Config{MinClient: map[string]Version{"android": {Minor: 30}}}, nil, slog.New(slog.DiscardHandler))
	open := guard.Open(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(http.StatusNoContent) }))
	for client, want := range map[string]int{"": http.StatusNoContent, "android/0.1.0": http.StatusUpgradeRequired} {
		rec := httptest.NewRecorder()
		req := httptest.NewRequestWithContext(t.Context(), http.MethodGet, "/", nil)
		if client != "" {
			req.Header.Set(ClientHeader, client)
		}
		open.ServeHTTP(rec, req)
		if rec.Code != want {
			t.Errorf("client %q: got %d, want %d", client, rec.Code, want)
		}
	}
}
