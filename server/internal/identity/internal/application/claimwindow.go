package application

import (
	"sync"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	claimWindow    = time.Hour
	claimPerWindow = 16
	claimWindowCap = 4096
)

type claimKey struct{ claimer, device string }

type claimCount struct {
	start time.Time
	n     int
}

// claimWindows counts the KeyPackages each claimer account took from each target device in a fixed window, in
// memory, so the limit is per replica. A counter whose window ended is the same as no counter, so sweeping them
// changes nothing.
type claimWindows struct {
	clock platform.Clock

	mu     sync.Mutex
	counts map[claimKey]*claimCount
	swept  time.Time
}

func newClaimWindows(clock platform.Clock) *claimWindows {
	return &claimWindows{clock: clock, counts: map[claimKey]*claimCount{}}
}

// take spends one claim of the claimer on each device and returns 0, or spends nothing and returns how long until
// the window of the first exhausted device ends.
func (w *claimWindows) take(claimer []byte, devices [][]byte) time.Duration {
	now := w.clock.Now()
	w.mu.Lock()
	defer w.mu.Unlock()
	if len(w.counts) > claimWindowCap && now.Sub(w.swept) >= time.Minute {
		w.swept = now
		for k, c := range w.counts {
			if now.Sub(c.start) >= claimWindow {
				delete(w.counts, k)
			}
		}
	}
	var wait time.Duration
	for _, d := range devices {
		if c, ok := w.counts[claimKey{string(claimer), string(d)}]; ok && now.Sub(c.start) < claimWindow && c.n >= claimPerWindow {
			wait = max(wait, c.start.Add(claimWindow).Sub(now))
		}
	}
	if wait > 0 {
		return wait
	}
	for _, d := range devices {
		key := claimKey{string(claimer), string(d)}
		c, ok := w.counts[key]
		if !ok || now.Sub(c.start) >= claimWindow {
			c = &claimCount{start: now}
			w.counts[key] = c
		}
		c.n++
	}
	return 0
}
