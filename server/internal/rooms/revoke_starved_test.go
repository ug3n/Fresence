package rooms_test

import (
	"fmt"
	"sync"
	"testing"
	"time"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const revokeWithin = 3 * time.Second

func (w *world) revokeWhile(owner, lost *person, workers int, call func(worker int)) time.Duration {
	w.t.Helper()
	stop := make(chan struct{})
	var flood sync.WaitGroup
	for i := range workers {
		flood.Go(func() {
			for {
				select {
				case <-stop:
					return
				default:
					call(i)
				}
			}
		})
	}
	time.Sleep(500 * time.Millisecond)
	link := owner.actor.RevokeLink(w.t, lost.actor, owner.head+1, owner.links[len(owner.links)-1])
	start := time.Now()
	_, err := w.accounts.AppendLink(w.t.Context(), &identityv1.AppendLinkRequest{AccountId: owner.actor.Account, SignedLink: testkit.LinkToProto(link)})
	took := time.Since(start)
	w.t.Logf("the revoke took %s", took.Round(time.Millisecond))
	close(stop)
	flood.Wait()
	if err != nil {
		w.t.Errorf("the revoke failed after %s: %v", took.Round(time.Millisecond), err)
	}
	return took
}

func TestAStrangerCannotHoldOffARevocation(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, mallory := w.register("anna"), w.register("mallory")
	lost := w.sibling(anna, "lost")
	anna.head, anna.links = lost.head, lost.links
	const rooms, padding = 4, 200
	groups := make([][]byte, rooms)
	for i := range groups {
		groups[i] = w.newGroup(mallory, fmt.Sprintf("room %d", i))
	}
	w.clock.Advance(10 * time.Second)
	nobody := testkit.NewActor(t, "nobody")

	took := w.revokeWhile(anna, lost, rooms, func(i int) {
		welcome := func(to *roomsv1.DeviceRef, n int) *roomsv1.WelcomeSend {
			return &roomsv1.WelcomeSend{To: to, KeyPackageRef: fmt.Appendf(nil, "kp-%d", n), Welcome: []byte("w")}
		}
		req := &roomsv1.SendCommitRequest{
			GroupId: groups[i], Commit: privateMessage(groups[i], 0, mls.ContentCommit), Meta: &roomsv1.Meta{Added: []*roomsv1.DeviceRef{anna.ref(), mallory.ref(), {AccountId: nobody.Account, DeviceId: nobody.Device()}}},
			Welcomes: []*roomsv1.WelcomeSend{welcome(anna.ref(), 0)},
		}
		for n := range padding {
			req.Welcomes = append(req.Welcomes, welcome(mallory.ref(), n+1))
		}
		req.Welcomes = append(req.Welcomes, welcome(&roomsv1.DeviceRef{AccountId: nobody.Account, DeviceId: nobody.Device()}, padding+1))
		if _, err := w.rooms.SendCommit(w.as(mallory), req); err == nil {
			t.Error("the commit with a Welcome to nobody was accepted")
		}
	})

	if took > revokeWithin {
		t.Fatalf("the revoke took %s while a stranger sent refused commits, want under %s", took, revokeWithin)
	}
}
