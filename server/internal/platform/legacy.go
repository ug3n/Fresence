package platform

import (
	"io"
	"net/http"
)

const (
	protocolTwoHeader = "Fresence-Protocol"
	serverProtocol    = "3"
)

// Released protocol 2 clients send protocolTwoHeader on every call and take only this header and body
// for "update the app". The release downloads of their updater send no such header.
func refuseProtocolTwo(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get(protocolTwoHeader) == "" {
			next.ServeHTTP(w, r)
			return
		}
		w.Header().Set(protocolTwoHeader, serverProtocol)
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusUpgradeRequired)
		_, _ = io.WriteString(w, `{"code":"protocol_version_unsupported","message":"update the app"}`)
	})
}
