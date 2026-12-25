package platform_test

import (
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestFairShare(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct{ limit, capacity, used, want int64 }{
		"the limit while the resource is free":   {limit: 100, capacity: 16000, used: 0, want: 100},
		"the limit while a sixteenth covers it":  {limit: 100, capacity: 16000, used: 14400, want: 100},
		"a sixteenth of what is free below that": {limit: 100, capacity: 16000, used: 15200, want: 50},
		"nothing of a full resource":             {limit: 100, capacity: 16000, used: 16000, want: 0},
		"never negative over capacity":           {limit: 100, capacity: 16000, used: 20000, want: 0},
	} {
		if got := platform.FairShare(c.limit, c.capacity, c.used); got != c.want {
			t.Errorf("%s: FairShare(%d, %d, %d) = %d, want %d", name, c.limit, c.capacity, c.used, got, c.want)
		}
	}
}

func TestFairShareHoldersNeverFillTheResource(t *testing.T) {
	t.Parallel()
	const capacity, limit = 1 << 20, 1 << 16
	var used int64
	for range 1000 {
		used += platform.FairShare(limit, capacity, used)
	}
	if used > capacity {
		t.Fatalf("1000 holders took %d of %d", used, capacity)
	}
}
