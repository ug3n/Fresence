package application

import (
	"errors"
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
)

type stepClock struct{ now time.Time }

func (c *stepClock) Now() time.Time { return c.now }

// burst creates uploads of the account until one is refused.
func burst(c *Creations, account string) (n int, refusal error) {
	for {
		if err := c.Admit([]byte(account)); err != nil {
			return n, err
		}
		c.Record([]byte(account))
		n++
	}
}

func TestTheServerStopsCreatingUploadsAtItsDailyCeiling(t *testing.T) {
	t.Parallel()
	clock := &stepClock{now: time.Now()}
	c := NewCreations(clock)
	start := clock.now

	first, err := burst(c, "first")
	for errors.Is(err, domain.ErrUploadRate) {
		clock.now = clock.now.Add(domain.UploadEvery)
		var more int
		more, err = burst(c, "first")
		first += more
	}
	if want := domain.DailyUploads / 17; first != want || !errors.Is(err, domain.ErrServerQuota) {
		t.Fatalf("one account created %d uploads in an empty day and got %v, want %d and the server quota", first, err, want)
	}

	total := first
	for i := range 2000 {
		n, _ := burst(c, "crowd"+strconv.Itoa(i))
		total += n
	}
	if total > domain.DailyUploads || total < domain.DailyUploads-16 {
		t.Fatalf("%d uploads in a day, ceiling %d", total, domain.DailyUploads)
	}
	if _, err := burst(c, "newcomer"); !errors.Is(err, domain.ErrServerQuota) {
		t.Fatalf("at the ceiling a new account gets %v", err)
	}

	clock.now = start.Add(48 * time.Hour)
	if n, _ := burst(c, "first"); n != domain.UploadBurst {
		t.Fatalf("a day later an account creates %d at once, want %d", n, domain.UploadBurst)
	}
}
