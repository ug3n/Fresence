package delivery_test

import (
	"bytes"
	"slices"
	"testing"
	"time"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (f *feed) waitDevices(what string, account []byte, want ...[]byte) {
	f.t.Helper()
	slices.SortFunc(want, bytes.Compare)
	platformtest.Eventually(f.t, what, func() bool {
		var online [][]byte
		for _, d := range f.presenceOf(account).GetDevices() {
			if d.GetOnline() {
				online = append(online, d.GetDeviceId())
			}
		}
		slices.SortFunc(online, bytes.Compare)
		return slices.EqualFunc(online, want, bytes.Equal)
	})
}

func (f *feed) deviceOf(account, device []byte) *deliveryv1.DevicePresence {
	for _, d := range f.presenceOf(account).GetDevices() {
		if bytes.Equal(d.GetDeviceId(), device) {
			return d
		}
	}
	return nil
}

func TestADeviceThatLeftIsSeenWhenItLeftThoughItPublishedNothing(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	second := w.sibling(alice)
	idle := w.subscribe(second)
	mine := w.subscribe(alice)
	mine.waitDevices("both", alice.actor.Account, alice.actor.Device(), second.actor.Device())
	w.clock.Advance(9 * time.Hour)
	left := w.clock.Now()

	idle.cancel()
	mine.waitDevices("the device that left", alice.actor.Account, alice.actor.Device())

	seen := mine.deviceOf(alice.actor.Account, second.actor.Device()).GetLastSeen()
	if seen == nil || left.Sub(seen.AsTime()).Abs() > time.Second {
		t.Fatalf("the device left at %v and is last seen at %v", left, seen.AsTime())
	}
}

func TestAnIdleRunningDeviceIsNamedOnlyToItsOwnAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	second := w.sibling(alice)
	member := w.subscribe(bob)
	idle := w.subscribe(alice)
	mine := w.subscribe(second)

	mine.waitDevices("the idle device in the open", alice.actor.Account, alice.actor.Device(), second.actor.Device())
	idle.waitDevices("the device that came", alice.actor.Account, alice.actor.Device(), second.actor.Device())
	idle.cancel()
	mine.waitDevices("the device that left", alice.actor.Account, second.actor.Device())
	w.setPresence(second, true)
	member.waitPresence("alice online", alice.actor.Account, true)

	if devices := member.presenceOf(alice.actor.Account).GetDevices(); len(devices) != 0 {
		t.Fatalf("a member was told %d devices", len(devices))
	}
}

func TestOwnDevicesAreNamedWithoutAnyRoom(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	second := w.sibling(alice)
	first := w.subscribe(alice)
	first.waitDevices("alone", alice.actor.Account, alice.actor.Device())

	w.subscribe(second)

	first.waitDevices("the second device", alice.actor.Account, alice.actor.Device(), second.actor.Device())
}
