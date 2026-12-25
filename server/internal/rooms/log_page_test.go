package rooms_test

import (
	"testing"
	"time"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
)

const largeMessageBytes = 320 << 10

func (w *world) sendLarge(p *person, group []byte, epoch uint64) error {
	w.t.Helper()
	w.clock.Advance(time.Second)
	msg := privateMessage(group, epoch, mls.ContentApplication)
	msg = append(msg, make([]byte, largeMessageBytes-len(msg))...)
	_, err := w.rooms.SendMessage(w.as(p), &roomsv1.SendMessageRequest{GroupId: group, Epoch: epoch, Message: msg})
	return err
}

func TestLogPageOfLargeMessagesIsBoundedInBytesAndTheCatchUpReachesTheHead(t *testing.T) {
	t.Parallel()
	const sent, pageBytes = 25, 4 << 20
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "large")
	for range sent {
		if err := w.sendLarge(alice, group, 0); err != nil {
			t.Fatal(err)
		}
	}

	var after uint64
	var read, pages int
	for {
		res, err := w.log(alice, group, after)
		if err != nil {
			t.Fatal(err)
		}
		bytes := 0
		for _, e := range res.GetEntries() {
			bytes += len(e.GetMessage())
		}
		if bytes > pageBytes {
			t.Fatalf("a page carries %d bytes, want at most %d", bytes, pageBytes)
		}
		if len(res.GetEntries()) == 0 {
			break
		}
		pages++
		read += len(res.GetEntries())
		after = res.GetEntries()[len(res.GetEntries())-1].GetSeq()
		if after >= res.GetHeadSeq() {
			break
		}
	}

	if read != sent || after != sent {
		t.Fatalf("read %d entries up to seq %d in %d pages, want %d", read, after, pages, sent)
	}
}
