package rooms_test

import (
	"bytes"
	"slices"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
)

const smallMessageBytes = 0

func slotOf(name string) []byte {
	slot := make([]byte, 16)
	copy(slot, name)
	return slot
}

// slotRequest pads the message to size bytes; a smaller size leaves it as it is.
func slotRequest(group []byte, epoch uint64, content uint8, slot []byte, size int) *roomsv1.SendMessageRequest {
	msg := privateMessage(group, epoch, content)
	msg = append(msg, make([]byte, max(size-len(msg), 0))...)
	return &roomsv1.SendMessageRequest{GroupId: group, Epoch: epoch, Message: msg, Slot: slot}
}

func (w *world) sendSlot(p *person, group []byte, epoch uint64, slot []byte, size int) error {
	w.t.Helper()
	w.clock.Advance(time.Second)
	_, err := w.rooms.SendMessage(w.as(p), slotRequest(group, epoch, mls.ContentApplication, slot, size))
	return err
}

func (w *world) mustSendSlot(p *person, group []byte, slot []byte, size int) {
	w.t.Helper()
	if err := w.sendSlot(p, group, 1, slot, size); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) mustLog(p *person, group []byte) *roomsv1.GetLogResponse {
	w.t.Helper()
	res, err := w.log(p, group, 0)
	if err != nil {
		w.t.Fatal(err)
	}
	return res
}

func seqs(res *roomsv1.GetLogResponse) []uint64 {
	out := make([]uint64, len(res.GetEntries()))
	for i, e := range res.GetEntries() {
		out[i] = e.GetSeq()
	}
	return out
}

func expectSeqs(t *testing.T, res *roomsv1.GetLogResponse, want ...uint64) {
	t.Helper()
	if got := seqs(res); !slices.Equal(got, want) {
		t.Fatalf("the log holds entries %v, want %v", got, want)
	}
}

func TestRewritesDoNotGrowTheRoomLog(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 3, GroupLogBytes: 1 << 20, DeviceLogBytes: 1 << 20, AccountLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "rewrites")

	for range 10 {
		w.mustSendSlot(alice, group, slotOf("section"), largeMessageBytes)
	}

	res := w.mustLog(bob, group)
	expectSeqs(t, res, 1, 11)
	if res.GetHeadSeq() != 11 || res.GetExpiredSeq() != 0 {
		t.Fatalf("head %d, expired %d, want 11 and 0", res.GetHeadSeq(), res.GetExpiredSeq())
	}
	w.mustSendSlot(bob, group, nil, largeMessageBytes)
	w.mustSendSlot(alice, group, slotOf("section"), largeMessageBytes)
	expectLogFull(t, w.sendSlot(bob, group, 1, nil, smallMessageBytes))
}

func TestADeviceCannotReplaceAnotherDevicesEntry(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	phone := w.sibling(alice, "phone")
	group := w.sharedGroup(alice, bob, "devices")
	w.mustCommit(alice, group, 1, []*person{phone}, nil)

	for _, p := range []*person{alice, phone, bob} {
		if err := w.sendSlot(p, group, 2, slotOf("section"), smallMessageBytes); err != nil {
			t.Fatal(err)
		}
	}

	expectSeqs(t, w.mustLog(alice, group), 1, 2, 3, 4, 5)
}

func TestAFullDeviceShareLeavesTheRoomForOthers(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{DeviceLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "share")
	w.mustSendSlot(alice, group, slotOf("avatar"), largeMessageBytes)
	for range 2 {
		w.mustSendSlot(alice, group, nil, largeMessageBytes)
	}

	expectLogFull(t, w.sendSlot(alice, group, 1, nil, largeMessageBytes))

	for range 3 {
		w.mustSendSlot(bob, group, nil, largeMessageBytes)
	}
	w.mustSendSlot(alice, group, slotOf("avatar"), largeMessageBytes)
}

func TestARefusedRewriteKeepsTheEntryItWouldReplace(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{DeviceLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "refused")
	w.mustSendSlot(alice, group, slotOf("card"), smallMessageBytes)
	for range 3 {
		w.mustSendSlot(alice, group, nil, largeMessageBytes)
	}

	expectLogFull(t, w.sendSlot(alice, group, 1, slotOf("card"), largeMessageBytes))

	expectSeqs(t, w.mustLog(bob, group), 1, 2, 3, 4, 5)
	w.mustSendSlot(alice, group, slotOf("card"), smallMessageBytes)
	expectSeqs(t, w.mustLog(bob, group), 1, 3, 4, 5, 6)
}

func TestAFullDeviceShareStillRemovesAMember(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{DeviceLogBytes: 3 * largeMessageBytes})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "removal")
	for range 3 {
		w.mustSendSlot(bob, group, nil, largeMessageBytes)
	}
	expectLogFull(t, w.sendSlot(bob, group, 1, nil, smallMessageBytes))

	w.mustCommit(bob, group, 1, nil, []*person{alice})
}

func TestTwoParallelWritesOfOneSlotLeaveOneEntry(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{GroupLogEvents: 4, DeviceLogBytes: 1 << 20})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "parallel")

	var wg sync.WaitGroup
	start := make(chan struct{})
	for range 8 {
		wg.Go(func() {
			<-start
			if _, err := w.rooms.SendMessage(w.as(alice), slotRequest(group, 1, mls.ContentApplication, slotOf("section"), largeMessageBytes)); err != nil {
				t.Error(err)
			}
		})
	}
	close(start)
	wg.Wait()

	expectSeqs(t, w.mustLog(bob, group), 1, 9)
	for range 2 {
		w.mustSendSlot(alice, group, nil, largeMessageBytes)
	}
	expectLogFull(t, w.sendSlot(bob, group, 1, nil, smallMessageBytes))
}

func TestGetLogReportsTheHighestSeqRemovedByAge(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{DeviceLogBytes: 3 * largeMessageBytes})
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "aged")
	w.mustSendSlot(alice, group, slotOf("section"), largeMessageBytes)
	w.mustSendSlot(alice, group, nil, largeMessageBytes)

	w.expireLogs()
	w.signIn(alice)
	w.signIn(bob)

	if res := w.mustLog(bob, group); res.GetExpiredSeq() != 3 || len(res.GetEntries()) != 0 {
		t.Fatalf("expired %d with entries %v, want 3 and none", res.GetExpiredSeq(), seqs(res))
	}
	w.mustSendSlot(alice, group, slotOf("section"), largeMessageBytes)
	for range 2 {
		w.mustSendSlot(alice, group, nil, largeMessageBytes)
	}
	res := w.mustLog(bob, group)
	expectSeqs(t, res, 4, 5, 6)
	if res.GetExpiredSeq() != 3 {
		t.Fatalf("expired %d, want 3", res.GetExpiredSeq())
	}
}

func TestSlotIsRefusedOnAProposalAndAtAnotherSize(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.sharedGroup(alice, bob, "malformed")

	for name, req := range map[string]*roomsv1.SendMessageRequest{
		"proposal": slotRequest(group, 1, mls.ContentProposal, slotOf("section"), smallMessageBytes),
		"short":    slotRequest(group, 1, mls.ContentApplication, bytes.Repeat([]byte{1}, 15), smallMessageBytes),
		"long":     slotRequest(group, 1, mls.ContentApplication, bytes.Repeat([]byte{1}, 17), smallMessageBytes),
	} {
		_, err := w.rooms.SendMessage(w.as(alice), req)
		if err == nil {
			t.Fatalf("%s: a slot was taken", name)
		}
		platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	}
}

func TestRewritesStayUnderTheSoloRoomLimit(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")
	group := w.newGroup(alice, "solo")

	for range 80 {
		if err := w.sendSlot(alice, group, 0, slotOf("section"), smallMessageBytes); err != nil {
			t.Fatal(err)
		}
	}

	expectSeqs(t, w.mustLog(alice, group), 80)
}
