package platform_test

import (
	"fmt"
	"runtime"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

type frozenClock struct{ now time.Time }

func (c frozenClock) Now() time.Time { return c.now }

func heapBytes() uint64 {
	runtime.GC()
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	return m.HeapAlloc
}

//nolint:paralleltest // it measures the heap of the process
func TestRefusedCallsOfOneSiteDoNotGrowTheLimiter(t *testing.T) {
	const subnets = 1 << 16
	limiter := platform.NewNetworkLimiter(frozenClock{now: time.Now()}, 1, 5)
	before := heapBytes()
	refused := 0

	for i := range subnets {
		if limiter.Take([]string{fmt.Sprintf("2001:db8:1:%x::/64", i), "2001:db8:1::/48"}) > 0 {
			refused++
		}
	}

	grown := int64(heapBytes()) - int64(before) //nolint:gosec // heap sizes fit
	runtime.KeepAlive(limiter)
	if grown > 1<<20 {
		t.Fatalf("%d calls of one /48, %d of them refused, hold %d KiB (%d bytes a call)", subnets, refused, grown>>10, grown/subnets)
	}
}
