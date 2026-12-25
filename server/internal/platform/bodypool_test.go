package platform_test

import (
	"fmt"
	"math/rand/v2"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	chunk        = 32 << 10
	largestCall  = 4<<20 + 5
	largeMessage = 320<<10 + 5
	largestOpen  = 64<<10 + 5
)

// arrive feeds n bytes into the body chunk by chunk, as a read would.
func arrive(h *platform.BodyHold, n int64) bool {
	for got := int64(0); got < n; {
		got = min(n, got+chunk)
		if !h.Cover(got) {
			return false
		}
	}
	return true
}

// fill takes all an owner can of the pool with bodies that are never finished.
func fill(pool *platform.BodyPool, whole int64, owner string) (held []*platform.BodyHold) {
	for {
		h := pool.Open(whole, owner)
		taken := arrive(h, chunk)
		for n := int64(2 * chunk); taken && n <= whole && h.Cover(n); n += chunk {
		}
		if !taken {
			return held
		}
		held = append(held, h)
	}
}

func TestLargestCallPassesOnAQuietServer(t *testing.T) {
	t.Parallel()
	pool := platform.NewSessionBodyPool()
	h := pool.Open(largestCall, "a")
	if !arrive(h, largestCall) {
		t.Fatal("the largest call was refused")
	}
	h.Leave()
	if used, keys := pool.Holders(); used != 0 || keys != 0 {
		t.Fatalf("after the call %d bytes and %d keys stay", used, keys)
	}
}

func TestAHundredStallingOwnersLeaveRoomForAnother(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		pool  func() *platform.BodyPool
		whole int64
		calls []int64
	}{
		"accounts": {platform.NewSessionBodyPool, largestCall, []int64{1 << 10, largeMessage}},
		"networks": {platform.NewPublicBodyPool, largestOpen, []int64{1 << 10}},
	} {
		for seed := range uint64(4) {
			pool := c.pool()
			order := rand.New(rand.NewPCG(seed, seed)) //nolint:gosec // a fixed order to replay
			// Bodies of different owners grow in turns, small and large ones.
			var bodies []*platform.BodyHold
			for i := range 100 {
				owner := fmt.Sprintf("o%d", i)
				for range 1 + order.IntN(3) {
					h := pool.Open(c.whole, owner)
					arrive(h, int64(order.IntN(int(c.whole))))
					bodies = append(bodies, h)
				}
			}
			var held []*platform.BodyHold
			for i := range 100 {
				held = append(held, fill(pool, c.whole, fmt.Sprintf("o%d", i))...)
			}
			for _, size := range c.calls {
				h := pool.Open(size, "other")
				if !arrive(h, size) {
					used, _ := pool.Holders()
					t.Fatalf("%s, seed %d: a call of %d bytes was refused with %d held", name, seed, size, used)
				}
				h.Leave()
			}
			for _, h := range append(held, bodies...) {
				h.Leave()
			}
			if used, keys := pool.Holders(); used != 0 || keys != 0 {
				t.Fatalf("%s: after all left %d bytes and %d keys stay", name, used, keys)
			}
		}
	}
}

func TestALargeCallLetThroughIsNotCutOffWhenThePoolFills(t *testing.T) {
	t.Parallel()
	pool := platform.NewSessionBodyPool()
	h := pool.Open(largestCall, "a")
	if !arrive(h, 1<<20) {
		t.Fatal("a large call was refused on a quiet server")
	}
	for i := range 100 {
		fill(pool, largestCall, fmt.Sprintf("o%d", i))
	}
	if !arrive(h, largestCall) {
		t.Fatal("the call was cut off halfway")
	}
	if used, _ := pool.Holders(); used > 80<<20 {
		t.Fatalf("%d bytes are held, over the pool", used)
	}
}
