package platform

import (
	"slices"
	"sync"
	"time"

	"golang.org/x/time/rate"
)

const (
	limiterCap = 16384
	// What an eviction leaves at most, so the walk over the map comes once in limiterCap - limiterKept new keys.
	limiterKept = limiterCap / 8 * 7
)

type keyedBucket struct {
	limiter *rate.Limiter
	used    time.Time
}

// KeyedLimiter is a token bucket per key on the platform clock, in memory, so the limit is per replica.
// It holds at most 16384 keys. A new key over that drops the full buckets, which carry no state, and then
// the longest unused ones down to 7/8: their keys start over with a full bucket.
type KeyedLimiter struct {
	clock Clock
	limit rate.Limit
	burst int

	mu      sync.Mutex
	buckets map[string]*keyedBucket
}

func NewKeyedLimiter(clock Clock, limit rate.Limit, burst int) *KeyedLimiter {
	return &KeyedLimiter{clock: clock, limit: limit, burst: burst, buckets: map[string]*keyedBucket{}}
}

// Take spends a token of the key and returns 0, or spends nothing and returns how long to wait for one.
func (l *KeyedLimiter) Take(key string) time.Duration {
	return l.TakeN(key, 1)
}

// Wait is how long TakeN would make the key wait; it spends nothing and adds no key.
func (l *KeyedLimiter) Wait(key string, n int) time.Duration {
	if n > l.burst {
		return rate.InfDuration
	}
	now := l.clock.Now()
	l.mu.Lock()
	defer l.mu.Unlock()
	b, ok := l.buckets[key]
	if !ok {
		return 0
	}
	b.used = now
	missing := float64(n) - b.limiter.TokensAt(now)
	if missing <= 0 {
		return 0
	}
	return time.Duration(missing / float64(l.limit) * float64(time.Second))
}

// TakeN is Take for n tokens at once; n above the burst is never granted.
func (l *KeyedLimiter) TakeN(key string, n int) time.Duration {
	if n > l.burst {
		return rate.InfDuration
	}
	now := l.clock.Now()
	l.mu.Lock()
	defer l.mu.Unlock()
	b, ok := l.buckets[key]
	if !ok {
		if len(l.buckets) >= limiterCap {
			l.evict(now)
		}
		b = &keyedBucket{limiter: rate.NewLimiter(l.limit, l.burst)}
		l.buckets[key] = b
	}
	b.used = now
	res := b.limiter.ReserveN(now, n)
	delay := res.DelayFrom(now)
	if delay > 0 {
		res.CancelAt(now)
	}
	return delay
}

func (l *KeyedLimiter) evict(now time.Time) {
	type drained struct {
		key  string
		used time.Time
	}
	left := make([]drained, 0, len(l.buckets))
	for key, b := range l.buckets {
		if b.limiter.TokensAt(now) >= float64(l.burst) {
			delete(l.buckets, key)
			continue
		}
		left = append(left, drained{key: key, used: b.used})
	}
	if len(left) <= limiterKept {
		return
	}
	slices.SortFunc(left, func(a, b drained) int { return a.used.Compare(b.used) })
	for _, oldest := range left[:len(left)-limiterKept] {
		delete(l.buckets, oldest.key)
	}
}
