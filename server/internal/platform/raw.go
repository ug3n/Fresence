package platform

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"strings"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
)

const statusClientClosedRequest = 499

// RawGuard wraps raw HTTP routes with what interceptors do for RPCs: the client version gate and
// authentication. A raw route answers plain status codes, so a refusal has no ErrorInfo body.
type RawGuard struct {
	auth     Authenticator
	minimums map[string]Version
	log      *slog.Logger
}

// NewRawGuard has a nil auth reject every authenticated route, as AccessInterceptor does.
func NewRawGuard(cfg Config, auth Authenticator, log *slog.Logger) *RawGuard {
	return &RawGuard{auth: auth, minimums: cfg.MinClient, log: log}
}

// Open applies the client version gate only.
func (g *RawGuard) Open(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if g.gate(w, r) {
			next.ServeHTTP(answerSilence(w, r))
		}
	})
}

// Authenticated requires a bearer token and puts the Principal into the request context.
func (g *RawGuard) Authenticated(next http.Handler) http.Handler {
	return g.Open(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		token, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		if !ok || token == "" || g.auth == nil {
			http.Error(w, "missing credentials", http.StatusUnauthorized)
			return
		}
		principal, err := g.auth.Authenticate(r.Context(), token)
		if errors.Is(err, ErrInvalidToken) {
			http.Error(w, "invalid credentials", http.StatusUnauthorized)
			return
		}
		if err != nil && errors.Is(r.Context().Err(), context.Canceled) {
			w.WriteHeader(statusClientClosedRequest)
			return
		}
		if err != nil {
			g.log.WarnContext(r.Context(), "raw_authentication_failed", "path", r.URL.Path, "error", err.Error())
			http.Error(w, "authentication failed", http.StatusServiceUnavailable)
			return
		}
		next.ServeHTTP(w, r.WithContext(context.WithValue(r.Context(), principalKey{}, principal)))
	}))
}

func (g *RawGuard) gate(w http.ResponseWriter, r *http.Request) bool {
	err := checkClientHeader(r.Header.Get(ClientHeader), g.minimums)
	if err == nil {
		return true
	}
	if connect.CodeOf(err) == connect.CodeFailedPrecondition {
		http.Error(w, WireReason(errorsv1.ErrorReason_ERROR_REASON_UPGRADE_REQUIRED), http.StatusUpgradeRequired)
	} else {
		http.Error(w, "malformed "+ClientHeader+" header", http.StatusBadRequest)
	}
	return false
}
