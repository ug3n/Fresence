package platform

import (
	"strconv"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"golang.org/x/time/rate"
)

type manualClock struct{ now time.Time }

func (c *manualClock) Now() time.Time { return c.now }

func TestKeyedLimiterKeepsKeysApartAndRefills(t *testing.T) {
	t.Parallel()
	clock := &manualClock{now: time.Unix(1000, 0)}
	l := NewKeyedLimiter(clock, 1, 2)
	for range 2 {
		if wait := l.Take("a"); wait != 0 {
			t.Fatalf("a token of the burst was refused, wait %v", wait)
		}
	}
	if wait := l.Take("a"); wait != time.Second {
		t.Fatalf("a drained key must wait a second for a token, got %v", wait)
	}
	if wait := l.Take("a"); wait != time.Second {
		t.Fatalf("a refusal must not spend a token, the next wait is %v", wait)
	}
	if wait := l.Take("b"); wait != 0 {
		t.Fatalf("another key shares the bucket of a, wait %v", wait)
	}
	clock.now = clock.now.Add(time.Second)
	if wait := l.Take("a"); wait != 0 {
		t.Fatalf("a token must come back after a second, wait %v", wait)
	}
}

func TestKeyedLimiterDropsFullBucketsFirstAtTheCap(t *testing.T) {
	t.Parallel()
	clock := &manualClock{now: time.Unix(1000, 0)}
	l := NewKeyedLimiter(clock, 1, 600)
	if wait := l.TakeN("drained", 600); wait != 0 {
		t.Fatalf("the whole burst was refused, wait %v", wait)
	}
	for i := range limiterCap - 1 {
		l.Take(strconv.Itoa(i))
	}
	clock.now = clock.now.Add(2 * time.Minute)
	if len(l.buckets) != limiterCap {
		t.Fatalf("keys were dropped before the cap was passed: %d left", len(l.buckets))
	}
	l.Take("fresh")
	if len(l.buckets) != 2 {
		t.Fatalf("every full bucket must go at the cap, %d keys left", len(l.buckets))
	}
	if wait := l.TakeN("drained", 600); wait != 8*time.Minute {
		t.Fatalf("the eviction forgot what the key spent: wait %v, want 8m", wait)
	}
}

func TestKeyedLimiterDropsTheLongestUnusedKeysDownToSevenEighths(t *testing.T) {
	t.Parallel()
	clock := &manualClock{now: time.Unix(1000, 0)}
	l := NewKeyedLimiter(clock, rate.Every(time.Hour), 2)
	for _, key := range []string{"quiet", "hammered", "asked"} {
		l.TakeN(key, 2)
	}
	clock.now = clock.now.Add(time.Second)
	for i := range limiterCap - 3 {
		l.Take(strconv.Itoa(i))
	}
	clock.now = clock.now.Add(time.Second)
	l.Take("hammered")
	l.Wait("asked", 1)
	l.Take("fresh")
	if len(l.buckets) != limiterKept+1 {
		t.Fatalf("an eviction must leave 7/8 of the cap for new keys to fill, %d keys left", len(l.buckets))
	}
	if l.Wait("hammered", 1) == 0 || l.Wait("asked", 1) == 0 {
		t.Fatal("a key that was just refused lost its drained bucket")
	}
	if wait := l.Wait("quiet", 1); wait != 0 {
		t.Fatalf("the longest unused key must go, wait %v", wait)
	}
}

func TestNetworkLimiterAddsNoKeyForACallItsSiteRefuses(t *testing.T) {
	t.Parallel()
	const burst = 5
	l := NewNetworkLimiter(&manualClock{now: time.Unix(1000, 0)}, 1, burst)
	var granted atomic.Int64
	var calls sync.WaitGroup
	for i := range 1000 {
		calls.Go(func() {
			if l.Take([]string{strconv.Itoa(i), "site"}) == 0 {
				granted.Add(1)
			}
		})
	}
	calls.Wait()
	if granted.Load() != burst*WiderNetworkFactor || len(l.narrow.buckets) != burst*WiderNetworkFactor {
		t.Fatalf("parallel calls of one site: %d granted, %d narrow keys, want %d of each",
			granted.Load(), len(l.narrow.buckets), burst*WiderNetworkFactor)
	}
}

func TestKeyedLimiterStaysCheapUnderManyActiveKeys(t *testing.T) {
	t.Parallel()
	clock := &manualClock{now: time.Unix(1000, 0)}
	l := NewKeyedLimiter(clock, 1, 30)
	const keys, allowed = 100_000, 64
	scans, held := 0, 0
	for i := range keys {
		l.Take(strconv.Itoa(i))
		if len(l.buckets) <= held {
			scans++
		}
		held = len(l.buckets)
	}
	if scans > allowed {
		t.Fatalf("%d fresh keys scanned the map %d times, want at most %d", keys, scans, allowed)
	}
	if len(l.buckets) > limiterCap {
		t.Fatalf("%d keys held, the cap is %d", len(l.buckets), limiterCap)
	}
}
