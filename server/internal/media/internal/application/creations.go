package application

import (
	"sync"
	"time"

	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const dailyWindow = 24 * time.Hour

type creation struct {
	at      time.Time
	account string
}

// uploadCalls bounds the requests about unfinished uploads: each is billed bucket calls, and a PATCH writes the
// incomplete part again. In memory, per replica.
type uploadCalls struct {
	accounts, all *platform.KeyedLimiter
}

func newUploadCalls(clock platform.Clock) uploadCalls {
	return uploadCalls{
		accounts: platform.NewKeyedLimiter(clock, rate.Every(domain.UploadCallEvery), domain.UploadCallBurst),
		all:      platform.NewKeyedLimiter(clock, rate.Every(domain.AllUploadCallEvery), domain.AllUploadCallBurst),
	}
}

// take spends a request of the account and of all and returns 0, or returns how long to wait. An account does not
// spend its own while all together have none.
func (c uploadCalls) take(account []byte) time.Duration {
	if wait := c.all.Wait("", 1); wait > 0 {
		return wait
	}
	if wait := c.accounts.Take(string(account)); wait > 0 {
		return wait
	}
	return c.all.Take("")
}

// Creations bounds what uploads cost in bucket calls, which deleting them does not give back. Each creation
// leaves at least five: the rate bounds one account, the window all accounts together. In memory, so both
// are per replica and start empty.
type Creations struct {
	clock platform.Clock
	rate  *platform.KeyedLimiter

	mu   sync.Mutex
	made []creation
	of   map[string]int64
}

func NewCreations(clock platform.Clock) *Creations {
	limiter := platform.NewKeyedLimiter(clock, rate.Every(domain.UploadEvery), domain.UploadBurst)
	return &Creations{clock: clock, rate: limiter, of: map[string]int64{}}
}

// Admit takes the rate for a try of the account or says why it may not create. A try the server cap refuses afterwards
// has used the rate, so refused uploads cannot keep the lock on all accounts busy.
func (c *Creations) Admit(account []byte) error {
	key := string(account)
	c.mu.Lock()
	defer c.mu.Unlock()
	now := c.clock.Now()
	c.forget(now)
	if c.of[key] >= platform.FairShare(domain.DailyUploads, domain.DailyUploads, int64(len(c.made))) {
		return domain.ErrServerQuota
	}
	if c.rate.Take(key) > 0 {
		return domain.ErrUploadRate
	}
	return nil
}

// Record counts an upload the bucket has created towards the day. One it refused or never answered is not counted:
// clients retry through an outage and would use up the day with nothing stored.
func (c *Creations) Record(account []byte) {
	key := string(account)
	c.mu.Lock()
	defer c.mu.Unlock()
	now := c.clock.Now()
	c.made = append(c.made, creation{at: now, account: key})
	c.of[key]++
}

func (c *Creations) forget(now time.Time) {
	for len(c.made) > 0 && now.Sub(c.made[0].at) >= dailyWindow {
		account := c.made[0].account
		if c.of[account]--; c.of[account] == 0 {
			delete(c.of, account)
		}
		c.made = c.made[1:]
	}
}
