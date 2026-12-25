package rooms_test

import (
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
)

func TestDevicesOfAnAccountShareOneMessageBudget(t *testing.T) {
	t.Parallel()
	const burst = 6
	w := newCappedWorld(t, rooms.Tuning{AccountMessageBurst: burst})
	phone, bob := w.register("alice"), w.register("bob")
	laptop := w.sibling(phone, "laptop")
	phoneRoom, laptopRoom, bobRoom := w.newGroup(phone, "phone"), w.newGroup(laptop, "laptop"), w.newGroup(bob, "bob")
	sendPhone := func() error {
		_, err := w.send(phone, phoneRoom, 0, mls.ContentApplication)
		return err
	}
	sendLaptop := func() error {
		_, err := w.send(laptop, laptopRoom, 0, mls.ContentApplication)
		return err
	}
	for range burst / 2 {
		if err := sendPhone(); err != nil {
			t.Fatal(err)
		}
		if err := sendLaptop(); err != nil {
			t.Fatal(err)
		}
	}

	err := sendLaptop()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	if got, _ := strconv.Atoi(platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]); got < 1 || got > 25 {
		t.Fatalf("retry_after_ms = %d, want about 25", got)
	}
	if _, err := w.send(bob, bobRoom, 0, mls.ContentApplication); err != nil {
		t.Fatalf("another account: %v", err)
	}

	// Past the burst of one device: had these refusals spent its tokens, the send after the wait would be refused.
	for range 200 {
		platformtest.Expect(t, sendPhone(), connect.CodeResourceExhausted, "rate_limited")
	}
	w.clock.Advance(25 * time.Millisecond)
	if err := sendPhone(); err != nil {
		t.Fatalf("after the named wait: %v", err)
	}
}
