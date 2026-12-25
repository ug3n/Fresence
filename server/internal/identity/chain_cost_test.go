package identity_test

import (
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
)

func TestRefusedAppendOfAStrangerDoesNotCostMoreOnALongChain(t *testing.T) {
	t.Parallel()
	const long = 201
	w := newWorld(t)
	owner, stranger := testkit.NewDevice("owner"), testkit.NewDevice("stranger")
	c := testkit.NewChain(t)
	w.create(c, owner)
	refused := func() time.Duration {
		best := time.Hour
		for range 5 {
			w.clock.Advance(time.Second)
			sl := c.Sign(stranger, testkit.Close())
			start := time.Now()
			if err := w.send(c, sl); err == nil {
				t.Fatal("a stranger closed the account")
			}
			best = min(best, time.Since(start))
		}
		return best
	}
	short := refused()
	for i := 0; len(c.Links) < long; i++ {
		w.clock.Advance(2 * time.Second)
		d := testkit.NewDevice("d" + strconv.Itoa(i))
		w.mustAppend(c, owner, testkit.AddDevice(d))
		w.mustAppend(c, owner, testkit.Revoke(d))
	}
	grown := refused()
	bytes := 0
	for _, l := range c.Links {
		bytes += len(l.Link) + len(l.Signer) + len(l.Sig)
	}
	t.Logf("refused append: %s with 1 link, %s with %d links; GetChain returns %d bytes", short, grown, len(c.Links), bytes)
	if grown > 5*short {
		t.Fatalf("a refused append costs %s on a chain of %d links and %s on a fresh one", grown, len(c.Links), short)
	}
}
