package application_test

import (
	"testing"

	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
)

func TestDeviceActiveAndChainHeadsAreAnsweredWithoutReplayingTheChain(t *testing.T) {
	t.Parallel()
	w := newLockWorld(t, "")
	peer, spare := testkit.NewDevice("peer"), testkit.NewDevice("spare")
	w.append(w.owner, testkit.AddDevice(peer))
	w.append(w.owner, testkit.AddDevice(spare))
	w.append(w.owner, testkit.Revoke(spare))

	stranger := testkit.NewDevice("stranger")
	reads := w.gate.linkReads.Load()
	for _, c := range []struct {
		device testkit.Device
		active bool
	}{{w.owner, true}, {peer, true}, {spare, false}, {stranger, false}} {
		head, active, err := w.chains.DeviceActive(t.Context(), w.id, c.device.ID())
		if err != nil || head != 3 || active != c.active {
			t.Fatalf("device %x: head %d active %v err %v, want head 3 active %v", c.device.ID()[:4], head, active, err, c.active)
		}
	}
	heads, err := w.chains.ChainHeads(t.Context(), [][]byte{w.id, []byte("unknown account")})
	if err != nil || len(heads) != 1 || heads[string(w.id)] != 3 {
		t.Fatalf("chain heads: %v, %v, want only the account at 3", heads, err)
	}
	if got := w.gate.linkReads.Load() - reads; got != 0 {
		t.Fatalf("DeviceActive and ChainHeads read the chain %d times, want none: the answer is a stored projection", got)
	}

	w.append(w.owner, testkit.Close())
	head, active, err := w.chains.DeviceActive(t.Context(), w.id, w.owner.ID())
	if err != nil || head != 4 || active {
		t.Fatalf("closed account: head %d active %v err %v, want head 4, inactive", head, active, err)
	}
}
