package identity_test

import (
	"fmt"
	"net/http"
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/playintegrity"
)

func TestRefusedDecodesOfOneMinuteDoNotSpendTheDay(t *testing.T) {
	t.Parallel()
	p := newPlayWorld(t, playintegrity.WithLimits(2, 10))
	for i := range 12 {
		_, _ = p.post(newGenesis(t, "burst"+strconv.Itoa(i)), fmt.Sprintf("203.0.113.%d", i+10), integrityProof("fake"))
	}
	decodes, _, _, _ := p.google.seen()
	if decodes != 2 {
		t.Fatalf("google saw %d decodes in the burst, want 2", decodes)
	}
	p.clock.Advance(time.Minute)
	status, body := p.register("honest")
	if status != http.StatusOK {
		t.Fatalf("google saw %d of the 10 decodes of the day, and an honest phone a minute later got %d %s", decodes, status, body)
	}
}
