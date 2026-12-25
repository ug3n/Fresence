package identity_test

import (
	"crypto/rand"
	"fmt"
	"net/http"
	"strings"
	"testing"
	"time"

	"go.uber.org/fx"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
)

func (w *world) sendProvisionFrom(addr string, channel []byte, size int) (int, string) {
	w.t.Helper()
	message := make([]byte, size)
	_, _ = rand.Read(message)
	return w.postOverHTTP("AccountService/SendProvision",
		&identityv1.SendProvisionRequest{ChannelId: channel, Message: message}, addr)
}

func (w *world) relayCounterMatches() {
	w.t.Helper()
	var drift int64
	w.scan(`SELECT (bytes - (SELECT coalesce(sum(octet_length(message) + 256), 0) FROM identity.provision_messages))::bigint
		FROM identity.provision_usage`, &drift)
	if drift != 0 {
		w.t.Fatalf("the counter of relay bytes is off by %d", drift)
	}
}

func TestPairingRelayRefusesStrangersOnceItHoldsTooMuch(t *testing.T) {
	t.Parallel()
	const networks, size, total = 40, 16 << 10, 256 << 10
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, limited(t, true), clock, fx.Supply(&identity.Tuning{ProvisionTotal: total}))
	channel := func(n int) []byte { return channelID(byte(n)) }

	accepted := 0
	for n := range networks {
		status, body := w.sendProvisionFrom(fmt.Sprintf("203.0.113.%d", n+1), channel(n), size)
		if status == http.StatusOK {
			accepted++
			continue
		}
		if status != http.StatusTooManyRequests || !strings.Contains(body, "provision_rate_limited") || retryAfter(t, body) <= 0 {
			t.Fatalf("a full relay: %d %s, want provision_rate_limited with a wait", status, body)
		}
	}
	if accepted != total/(size+256) {
		t.Fatalf("%d of %d addresses stored a message under a total of %d bytes", accepted, networks, total)
	}
	w.relayCounterMatches()

	clock.Advance(10 * time.Minute)
	for n := range accepted {
		if status, body := w.sendProvisionFrom(fmt.Sprintf("198.51.100.%d", n+1), channel(n), size); status != http.StatusOK {
			t.Fatalf("channel %d after its message expired: %d %s", n, status, body)
		}
	}
	w.relayCounterMatches()
}

func TestSendingToTheRelayHasItsOwnBytesPerNetwork(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, limited(t, true), clock)
	const flooder, home = "203.0.113.1", "203.0.113.2"

	if status, body := w.sendProvisionFrom(flooder, channelID(1), 16<<10); status != http.StatusOK {
		t.Fatalf("a message of the largest size: %d %s", status, body)
	}
	status, body := w.sendProvisionFrom(flooder, channelID(2), 16<<10)
	if status != http.StatusTooManyRequests || !strings.Contains(body, "provision_rate_limited") {
		t.Fatalf("a second 16 KiB within ten minutes: %d %s, want provision_rate_limited", status, body)
	}
	if status, body := w.sendProvisionFrom(flooder, channelID(2), 16<<10-512); status != http.StatusOK {
		t.Fatalf("the rest of the budget: %d %s", status, body)
	}
	for _, addr := range []string{flooder, home} {
		if status, body := w.postOverHTTP("AccountService/ReceiveProvision", &identityv1.ReceiveProvisionRequest{ChannelId: channelID(1)}, addr); status != http.StatusOK {
			t.Fatalf("polling from %s after sending was refused: %d %s", addr, status, body)
		}
	}
	for i, size := range []int{116, 148, 82} {
		if status, body := w.sendProvisionFrom(home, channelID(3), size); status != http.StatusOK {
			t.Fatalf("message %d of a pairing from another network: %d %s", i, status, body)
		}
	}

	clock.Advance(5 * time.Minute)
	if status, _ := w.sendProvisionFrom(flooder, channelID(2), 16<<10); status != http.StatusTooManyRequests {
		t.Fatalf("the budget came back within five minutes: %d", status)
	}
	clock.Advance(5 * time.Minute)
	if status, body := w.sendProvisionFrom(flooder, channelID(2), 16<<10); status != http.StatusOK {
		t.Fatalf("ten minutes later: %d %s", status, body)
	}
}
