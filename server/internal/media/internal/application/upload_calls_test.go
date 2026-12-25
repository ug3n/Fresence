package application

import (
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
)

func TestManyAccountsDoNotAskTheBucketWithoutEnd(t *testing.T) {
	t.Parallel()
	clock := &stepClock{now: time.Now()}
	calls := newUploadCalls(clock)

	taken := 0
	for i := range 2 * domain.AllUploadCallBurst / domain.UploadCallBurst {
		for calls.take([]byte(strconv.Itoa(i))) == 0 {
			taken++
		}
	}
	if taken != domain.AllUploadCallBurst {
		t.Fatalf("%d requests of many accounts at once, want %d", taken, domain.AllUploadCallBurst)
	}

	late := []byte("late")
	for range 3 * domain.UploadCallBurst {
		if wait := calls.take(late); wait <= 0 || wait > domain.AllUploadCallEvery {
			t.Fatalf("an account over the shared rate waits %v, want at most %v", wait, domain.AllUploadCallEvery)
		}
	}
	clock.now = clock.now.Add(time.Duration(domain.UploadCallBurst) * domain.AllUploadCallEvery)
	own := 0
	for calls.take(late) == 0 {
		own++
	}
	if own != domain.UploadCallBurst {
		t.Fatalf("refusals by the shared rate cost the account its own: %d left, want %d", own, domain.UploadCallBurst)
	}
}
