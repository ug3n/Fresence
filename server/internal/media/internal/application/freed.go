package application

import (
	"sync"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Freed remembers the bytes removed within domain.FreedKept: the storage still has their blocks on disk, so the
// total cap goes on counting them. One total per account and minute. In memory: per replica, starts empty, and
// records nothing without a total cap.
type Freed struct {
	clock  platform.Clock
	capped bool

	mu      sync.Mutex
	minutes []freedMinute
	of      map[string]int64
	total   int64
}

type freedMinute struct {
	start time.Time
	of    map[string]int64
}

func NewFreed(clock platform.Clock, settings Settings) *Freed {
	return &Freed{clock: clock, capped: settings.TotalLimit > 0, of: map[string]int64{}}
}

// PartReplaced records an incomplete-part object of size bytes that the storage of tus uploads deleted.
func (f *Freed) PartReplaced(account []byte, size int64) {
	f.add(account, size)
}

// add records the removal of size bytes of an account from the storage.
func (f *Freed) add(account []byte, size int64) {
	if !f.capped || size <= 0 {
		return
	}
	key, charge := string(account), domain.Charge(size)
	f.mu.Lock()
	defer f.mu.Unlock()
	now := f.clock.Now()
	f.forget(now)
	start := now.Truncate(time.Minute)
	if n := len(f.minutes); n == 0 || f.minutes[n-1].start.Before(start) {
		f.minutes = append(f.minutes, freedMinute{start: start, of: map[string]int64{}})
	}
	f.minutes[len(f.minutes)-1].of[key] += charge
	f.of[key] += charge
	f.total += charge
}

// bytes is what an account and all accounts together have removed lately.
func (f *Freed) bytes(account []byte) (own, total int64) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.forget(f.clock.Now())
	return f.of[string(account)], f.total
}

func (f *Freed) forget(now time.Time) {
	for len(f.minutes) > 0 && now.Sub(f.minutes[0].start) >= domain.FreedKept+time.Minute {
		for account, n := range f.minutes[0].of {
			if f.of[account] -= n; f.of[account] == 0 {
				delete(f.of, account)
			}
			f.total -= n
		}
		f.minutes = f.minutes[1:]
	}
}
