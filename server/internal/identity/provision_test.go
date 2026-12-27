package identity_test

import (
	"bytes"
	"net/http"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func channelID(b byte) []byte { return bytes.Repeat([]byte{b}, 16) }

func (w *world) sendProvision(channel []byte, message []byte) (*identityv1.SendProvisionResponse, error) {
	return w.accounts.SendProvision(w.t.Context(), &identityv1.SendProvisionRequest{ChannelId: channel, Message: message})
}

func (w *world) receiveProvision(channel []byte, after uint32) []string {
	w.t.Helper()
	req := &identityv1.ReceiveProvisionRequest{ChannelId: channel}
	if after > 0 {
		req.AfterSeq = &after
	}
	res, err := w.accounts.ReceiveProvision(w.t.Context(), req)
	if err != nil {
		w.t.Fatal(err)
	}
	var out []string
	for _, m := range res.GetMessages() {
		out = append(out, string(m.GetMessage()))
	}
	return out
}

func TestProvisioningRelaysSealedMessagesBetweenTwoParties(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	channel := channelID(1)

	if got := w.receiveProvision(channel, 0); len(got) != 0 {
		t.Fatalf("an unused channel holds %v", got)
	}
	res, err := w.sendProvision(channel, []byte("join"))
	if err != nil || res.GetSeq() != 1 {
		t.Fatalf("first message: %v %v", res, err)
	}
	res, err = w.sendProvision(channel, []byte("offer"))
	if err != nil || res.GetSeq() != 2 {
		t.Fatalf("second message: %v %v", res, err)
	}
	if got := w.receiveProvision(channel, 0); len(got) != 2 || got[0] != "join" || got[1] != "offer" {
		t.Fatalf("whole channel: %v", got)
	}
	if got := w.receiveProvision(channel, 1); len(got) != 1 || got[0] != "offer" {
		t.Fatalf("after seq 1: %v", got)
	}
	if got := w.receiveProvision(channelID(2), 0); len(got) != 0 {
		t.Fatalf("another channel sees %v", got)
	}
}

func TestProvisioningChannelTakesThreeMessages(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	channel := channelID(1)
	for range 3 {
		if _, err := w.sendProvision(channel, []byte("m")); err != nil {
			t.Fatal(err)
		}
	}
	_, err := w.sendProvision(channel, []byte("fourth"))
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "provision_quota")
	if got := w.receiveProvision(channel, 0); len(got) != 3 {
		t.Fatalf("channel holds %d messages after a refused fourth, want 3", len(got))
	}
}

func TestProvisioningMessageSizeAndChannelIDAreChecked(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	if _, err := w.sendProvision(channelID(1), make([]byte, 16<<10)); err != nil {
		t.Fatalf("message at the limit: %v", err)
	}
	_, err := w.sendProvision(channelID(1), make([]byte, 16<<10+1))
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "provision_message_too_large")
	_, err = w.sendProvision(channelID(1), nil)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "provision_message_too_large")
	_, err = w.sendProvision(make([]byte, 15), []byte("m"))
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "provision_channel_invalid")
	_, err = w.accounts.ReceiveProvision(t.Context(), &identityv1.ReceiveProvisionRequest{ChannelId: make([]byte, 17)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "provision_channel_invalid")
}

func TestProvisioningChannelIsDroppedTenMinutesAfterItsFirstMessage(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	channel := channelID(1)
	if _, err := w.sendProvision(channel, []byte("first")); err != nil {
		t.Fatal(err)
	}
	clock.Advance(9 * time.Minute)
	if _, err := w.sendProvision(channel, []byte("second")); err != nil {
		t.Fatal(err)
	}
	clock.Advance(time.Minute)
	if got := w.receiveProvision(channel, 0); len(got) != 0 {
		t.Fatalf("channel still holds %v ten minutes after its first message", got)
	}

	res, err := w.sendProvision(channel, []byte("again"))
	if err != nil || res.GetSeq() != 1 {
		t.Fatalf("a new exchange on the dropped channel: %v %v, want a fresh seq 1", res, err)
	}
	if got := w.receiveProvision(channel, 0); len(got) != 1 || got[0] != "again" {
		t.Fatalf("fresh channel: %v", got)
	}
}

func TestProvisioningAnswersWithTheServerTimeAlsoOnAnEmptyChannel(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	expectServerTime := func() {
		t.Helper()
		res, err := w.accounts.ReceiveProvision(t.Context(), &identityv1.ReceiveProvisionRequest{ChannelId: channelID(1)})
		if err != nil {
			t.Fatal(err)
		}
		if res.GetServerTime() == nil || !res.GetServerTime().AsTime().Equal(clock.Now()) {
			t.Fatalf("server time %v with %d messages, want %v", res.GetServerTime(), len(res.GetMessages()), clock.Now())
		}
	}

	expectServerTime()
	clock.Advance(3 * time.Hour)
	if _, err := w.sendProvision(channelID(1), []byte("join")); err != nil {
		t.Fatal(err)
	}
	expectServerTime()
}

func TestProvisioningIsRateLimitedPerNetwork(t *testing.T) {
	t.Parallel()
	w := newWorldOn(t, limited(t, true), &fakeClock{now: time.Now()})
	read := func(addr string) (int, string) {
		return w.postOverHTTP("AccountService/ReceiveProvision", &identityv1.ReceiveProvisionRequest{ChannelId: channelID(1)}, addr)
	}
	for i := range 100 {
		if status, body := read("2001:db8:9:1::1"); status != http.StatusOK {
			t.Fatalf("request %d: %d %s", i, status, body)
		}
	}
	status, body := read("2001:db8:9:1::2")
	if status != http.StatusTooManyRequests || !strings.Contains(body, "provision_rate_limited") {
		t.Fatalf("101st request from one /64: %d %s, want provision_rate_limited", status, body)
	}
	if status, body := read("203.0.113.5"); status != http.StatusOK {
		t.Fatalf("another network: %d %s", status, body)
	}
}
