package rooms_test

import (
	"fmt"
	"sync"
	"testing"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

type crowd struct {
	w      *world
	joiner *person
	owner  *person
	rooms  [][]byte
}

func newCrowd(t *testing.T, size int) *crowd {
	t.Helper()
	w := newWorld(t)
	c := &crowd{w: w, joiner: w.register("joiner")}
	for range size {
		c.w.ackWelcomes(c.welcome(c.joiner), true)
	}
	return c
}

// welcome adds the device to a new room and leaves its Welcome pending.
func (c *crowd) welcome(who *person) *person {
	c.w.t.Helper()
	i := len(c.rooms)
	if i%domain.MaxRoomsCreatedPerDay == 0 {
		c.owner = c.w.register(fmt.Sprintf("owner %d", i))
	}
	group := c.w.newGroup(c.owner, fmt.Sprintf("room %d", i))
	c.w.mustCommitUnjoined(c.owner, group, 0, []*person{who}, nil)
	c.rooms = append(c.rooms, group)
	return who
}

func (c *crowd) expectMember(who *person, group []byte, epoch uint64, want bool) {
	c.w.t.Helper()
	_, err := c.w.send(who, group, epoch, 1)
	if want && err != nil {
		c.w.t.Fatalf("a confirmed device cannot write: %v", err)
	}
	if !want && connect.CodeOf(err) != connect.CodeNotFound {
		c.w.t.Fatalf("a device that was not confirmed writes: %v, want not found", err)
	}
}

func (w *world) pendingIDs(p *person) []uint64 {
	w.t.Helper()
	got, err := w.rooms.GetWelcomes(w.as(p), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	ids := make([]uint64, len(got.GetWelcomes()))
	for i, welcome := range got.GetWelcomes() {
		ids[i] = welcome.GetId()
	}
	return ids
}

func TestThe501stJoinByInviteIsRefusedWithRoomQuota(t *testing.T) {
	t.Parallel()
	c := newCrowd(t, domain.MaxActiveRooms-1)
	w := c.w
	own := domain.AccountGroupID(c.joiner.actor.Account)
	if _, err := w.rooms.CreateGroup(w.as(c.joiner), &roomsv1.CreateGroupRequest{GroupId: own}); err != nil {
		t.Fatal(err)
	}
	host := w.register("host")
	last, over := w.newGroup(host, "last"), w.newGroup(host, "over")
	w.invite(host, last)
	w.invite(host, over)

	w.ask(c.joiner, last, 1)
	w.mustCommit(host, last, 0, []*person{c.joiner}, nil)

	err := w.joinAs(c.joiner, over, c.joiner.actor.Device(), 2)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "room_quota")
	w.expectWaiting(host, 0)

	w.invite(c.owner, c.rooms[len(c.rooms)-1])
	if err := w.joinAs(c.joiner, c.rooms[len(c.rooms)-1], c.joiner.actor.Device(), 3); err != nil {
		t.Fatalf("a request for a room the account is in: %v", err)
	}
}

func TestAnAccountAtTheAckCapConfirmsNoNewRoomButASecondDeviceAndTheAccountGroup(t *testing.T) {
	t.Parallel()
	c := newCrowd(t, domain.MaxActiveRooms+domain.MaxActiveRoomsOverrun-1)
	w := c.w
	c.welcome(c.joiner)
	lastOwner := c.owner
	c.welcome(c.joiner)
	ids := w.pendingIDs(c.joiner)
	if _, err := w.rooms.AckWelcomes(w.as(c.joiner), &roomsv1.AckWelcomesRequest{JoinedIds: ids}); err != nil {
		t.Fatalf("an ack that holds a room past the cap: %v", err)
	}
	last, over := c.rooms[len(c.rooms)-2], c.rooms[len(c.rooms)-1]
	c.expectMember(c.joiner, last, 1, true)
	c.expectMember(c.joiner, over, 1, false)
	if left := w.pendingIDs(c.joiner); len(left) != 1 || left[0] != ids[1] {
		t.Fatalf("pending %v, want the refused Welcome %d alone", left, ids[1])
	}

	second := w.sibling(c.joiner, "second")
	own := domain.AccountGroupID(c.joiner.actor.Account)
	if _, err := w.rooms.CreateGroup(w.as(c.joiner), &roomsv1.CreateGroupRequest{GroupId: own}); err != nil {
		t.Fatal(err)
	}
	w.mustCommit(c.joiner, own, 0, []*person{second}, nil)
	c.expectMember(second, own, 1, true)
	w.mustCommit(lastOwner, last, 1, []*person{second}, nil)
	c.expectMember(second, last, 2, true)

	rejected := w.pendingIDs(c.joiner)
	if _, err := w.rooms.AckWelcomes(w.as(c.joiner), &roomsv1.AckWelcomesRequest{RejectedIds: rejected}); err != nil {
		t.Fatal(err)
	}
	if left := w.pendingIDs(c.joiner); len(left) != 0 {
		t.Fatalf("pending %v after a rejection at the cap", left)
	}
}

func TestParallelAcksDoNotPassTheRoomCap(t *testing.T) {
	t.Parallel()
	const racers = 8
	c := newCrowd(t, domain.MaxActiveRooms+domain.MaxActiveRoomsOverrun-1)
	w := c.w
	for range racers {
		c.welcome(c.joiner)
	}
	ids := w.pendingIDs(c.joiner)

	var wg sync.WaitGroup
	start := make(chan struct{})
	for _, id := range ids {
		ctx := w.as(c.joiner)
		wg.Go(func() {
			<-start
			if _, err := w.rooms.AckWelcomes(ctx, &roomsv1.AckWelcomesRequest{JoinedIds: []uint64{id}}); err != nil {
				t.Error(err)
			}
		})
	}
	close(start)
	wg.Wait()

	if left := len(w.pendingIDs(c.joiner)); left != racers-1 {
		t.Fatalf("%d of %d rooms confirmed by parallel acks, want 1", racers-left, racers)
	}
}
