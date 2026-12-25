package rooms_test

import (
	"fmt"
	"testing"
	"time"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const accountDevices = 10

func padded(group []byte, epoch uint64, content uint8) []byte {
	msg := privateMessage(group, epoch, content)
	return append(msg, make([]byte, largeMessageBytes-len(msg))...)
}

func (w *world) fillAlone(p *person, label string, siblings int) (calls, bytes int) {
	w.t.Helper()
	groups := make([][]byte, 0, unlinkedRoomLimit+1)
	for i := range unlinkedRoomLimit {
		groups = append(groups, w.newGroup(p, fmt.Sprintf("%s-%d", label, i)))
	}
	own := accountGroupOf(p)
	if _, err := w.rooms.CreateGroup(w.as(p), &roomsv1.CreateGroupRequest{GroupId: own}); err != nil {
		w.t.Fatal(err)
	}
	groups = append(groups, own)
	epochs := make([]uint64, len(groups))
	for i, group := range groups {
		for w.sendLarge(p, group, 0) == nil {
			calls, bytes = calls+1, bytes+largeMessageBytes
		}
		for w.commitPadded(p, group, epochs[i]) == nil {
			calls, bytes, epochs[i] = calls+1, bytes+largeMessageBytes, epochs[i]+1
		}
	}
	for i := range siblings {
		other := w.sibling(p, fmt.Sprintf("%s-device-%d", label, i))
		p.head, p.links = other.head, other.links
		if err := w.commitLarge(p, groups[0], epochs[0], repeat(other, 8)); err != nil {
			w.t.Logf("welcomes stop at device %d: %v", i, err)
			break
		}
		calls, bytes, epochs[0] = calls+8, bytes+8*largeMessageBytes, epochs[0]+8
	}
	return calls, bytes
}

func (w *world) commitPadded(p *person, group []byte, epoch uint64) error {
	w.t.Helper()
	w.clock.Advance(2 * time.Second)
	_, err := w.rooms.SendCommit(w.as(p), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: epoch, Commit: padded(group, epoch, mls.ContentCommit), Meta: &roomsv1.Meta{},
	})
	return err
}

func TestFreeAccountsOfOneNetworkDoNotRefuseEverybodyElse(t *testing.T) {
	t.Parallel()
	const serverCap, accountsPerNetworkHour = 256 << 20, 5
	w := newWorldTuned(t, func(c *platform.Config) {
		c.EnforceTiers = true
		c.RoomLogTotalLimit = serverCap
	})
	victim := w.register("victim")
	room := w.newGroup(victim, "victim")

	calls, bytes := 0, 0
	for i := range accountsPerNetworkHour {
		label := fmt.Sprintf("mallory-%d", i)
		c, b := w.fillAlone(w.register(label), label, accountDevices-1)
		calls, bytes = calls+c, bytes+b
	}
	w.signIn(victim)

	if err := w.sendLarge(victim, room, 0); err != nil {
		t.Fatalf("%d unlinked accounts hold %.1f of %d MiB after %d calls, and another account is refused: %v", accountsPerNetworkHour, float64(bytes)/(1<<20), serverCap>>20, calls, err)
	}
}

func TestAFreeAccountHoldsNoMoreThanItsTierGives(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, func(c *platform.Config) { c.EnforceTiers = true })
	mallory := w.register("mallory")

	calls, bytes := w.fillAlone(mallory, "mallory", accountDevices-1)

	if limit := int(platform.DefaultTierLimits.Unlinked.MaxLogBytes); bytes > limit {
		t.Fatalf("one unlinked account holds %.1f MiB after %d calls, its tier gives %d MiB", float64(bytes)/(1<<20), calls, limit>>20)
	}
}
