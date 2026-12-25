package identity_test

import (
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"
)

type lockedLog struct {
	mu  sync.Mutex
	buf strings.Builder
}

func (l *lockedLog) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.buf.Write(p) //nolint:wrapcheck // a strings.Builder never fails
}

func (l *lockedLog) Len() int {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.buf.Len()
}

func TestGarbageOfGoogleTokenEndpointStaysOutOfTheLog(t *testing.T) {
	t.Parallel()
	log := &lockedLog{}
	w := tokenWorld(t, 5*time.Second, slog.New(slog.NewTextHandler(log, nil)), func(rw http.ResponseWriter, _ *http.Request) {
		rw.WriteHeader(http.StatusBadGateway)
		_, _ = rw.Write([]byte(strings.Repeat("g", 1<<20)))
	})
	_, _ = w.post(newGenesis(t, "garbage"), integrityNetwork, integrityProof("x"))
	if got := log.Len(); got > 4<<10 {
		t.Fatalf("one registration wrote %d bytes to the log", got)
	}
}
