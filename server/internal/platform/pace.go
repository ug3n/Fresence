package platform

import (
	"errors"
	"io"
	"net/http"
	"sync/atomic"
	"time"
)

// Pace is the least a peer may move: Rate bytes a second, behind which it may fall by Window of waiting for it.
type Pace struct {
	Rate   int
	Window time.Duration
}

type allowance struct {
	pace Pace
	left time.Duration
}

func newAllowance(pace Pace) allowance {
	return allowance{pace: pace, left: pace.Window}
}

// patience is how long the next wait for the peer may last.
func (a *allowance) patience(stall time.Duration) time.Duration {
	return min(stall, a.left)
}

// spend counts a wait that moved n bytes and tells whether the peer still keeps the pace.
func (a *allowance) spend(waited time.Duration, n int) bool {
	a.left = min(a.left-waited+time.Duration(n)*time.Second/time.Duration(a.pace.Rate), a.pace.Window)
	return a.left > 0
}

// PacedBody ends a request body that falls behind its pace. Only the time inside Read counts, so a reader
// that pauses, as for a slow store, is not cut.
type PacedBody struct {
	io.ReadCloser
	allowance allowance
	timer     *time.Timer
	behind    error
	cut       atomic.Bool
}

// NewPacedBody reads the body of the request answered by w, and fails with behind once it is too slow.
func NewPacedBody(w http.ResponseWriter, body io.ReadCloser, pace Pace, behind error) *PacedBody {
	rc := http.NewResponseController(w)
	timer := time.AfterFunc(pace.Window, func() { _ = rc.SetReadDeadline(time.Now()) })
	timer.Stop()
	return &PacedBody{ReadCloser: body, allowance: newAllowance(pace), timer: timer, behind: behind}
}

func (b *PacedBody) Read(p []byte) (int, error) {
	start := time.Now()
	b.timer.Reset(b.allowance.left)
	n, err := b.ReadCloser.Read(p)
	pastDeadline := !b.timer.Stop()
	keepsPace := b.allowance.spend(time.Since(start), n)
	if (pastDeadline || !keepsPace) && !errors.Is(err, io.EOF) {
		b.cut.Store(true)
		return n, b.behind
	}
	return n, err //nolint:wrapcheck // io.EOF has to stay itself
}

// Cut tells whether the body was ended for being too slow.
func (b *PacedBody) Cut() bool {
	return b.cut.Load()
}
