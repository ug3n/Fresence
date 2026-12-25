package application

import (
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
)

func TestRemovedBytesTakeOneTotalPerAccountAndMinuteAndExpire(t *testing.T) {
	t.Parallel()
	clock := &stepClock{now: time.Now().Truncate(time.Minute)}
	f := NewFreed(clock, Settings{TotalLimit: 1 << 30})
	for range 100 {
		f.add([]byte("alice"), 1)
	}
	f.add([]byte("bob"), domain.MinCharge)

	if own, total := f.bytes([]byte("alice")); own != 100*domain.MinCharge || total != 101*domain.MinCharge {
		t.Fatalf("own %d, total %d", own, total)
	}
	if len(f.minutes) != 1 || len(f.minutes[0].of) != 2 {
		t.Fatalf("101 removals of two accounts in a minute are kept as %v", f.minutes)
	}
	clock.now = clock.now.Add(domain.FreedKept + time.Minute)
	if _, total := f.bytes([]byte("alice")); total != 0 || len(f.minutes) != 0 || len(f.of) != 0 {
		t.Fatalf("past the window: total %d, %d minutes, %d accounts", total, len(f.minutes), len(f.of))
	}
}
