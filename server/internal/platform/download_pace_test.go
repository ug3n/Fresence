package platform_test

import (
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// behindAProxy is a proxy with a 4 MB send buffer: nothing while a third of it drains to the client at
// perSecond, then as much at once.
func behindAProxy(perSecond int) []platform.Write {
	const chunk, third = 32 << 10, 4 << 20 / 3
	writes := make([]platform.Write, 0, 10*third/chunk)
	for range 10 {
		writes = append(writes, platform.Write{Waited: third * time.Second / time.Duration(perSecond), Bytes: chunk})
		for range third/chunk - 1 {
			writes = append(writes, platform.Write{Bytes: chunk})
		}
	}
	return writes
}

func TestTheDefaultsOfADownloadKeepASlowReaderBehindAProxyAndCutADripping(t *testing.T) {
	t.Parallel()
	dripping := make([]platform.Write, 10)
	for i := range dripping {
		dripping[i] = platform.Write{Waited: time.Minute, Bytes: 32 << 10}
	}
	for name, c := range map[string]struct {
		writes []platform.Write
		cut    bool
	}{
		"20 KB/s behind a proxy": {writes: behindAProxy(20_000)},
		"10 KB/s behind a proxy": {writes: behindAProxy(10_000)},
		"32 KiB a minute":        {writes: dripping, cut: true},
	} {
		slots := platform.NewDownloadSlots(platform.ClientAddress{}, 1, 1, 0, platform.Pace{})
		if got := platform.CutsDownload(slots, c.writes); got != c.cut {
			t.Errorf("%s: cut %v, want %v", name, got, c.cut)
		}
	}
}
