package platform_test

import (
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestDownloadSlotsOfAllNetworksTogetherAreCapped(t *testing.T) {
	t.Parallel()
	slots := platform.NewDownloadSlots(platform.ClientAddress{}, 2, 3, 0, platform.Pace{})
	acquire := func(network string) (func(), bool) { return slots.Acquire([]string{network}) }
	first, _ := acquire("a")
	second, _ := acquire("a")
	acquire("b")

	if _, ok := acquire("c"); ok {
		t.Fatal("a fourth download beside three of three")
	}
	first()
	second()
	for range 2 {
		if _, ok := acquire("c"); !ok {
			t.Fatal("a released slot, or one of a refused download, stays taken")
		}
	}
}
