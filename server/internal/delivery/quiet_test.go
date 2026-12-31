package delivery_test

import (
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func (w *world) sendQuiet(group []byte, from *person, content uint8) error {
	w.clock.Advance(2 * time.Second)
	epoch := w.epochs[string(group)]
	_, err := w.rooms.SendMessage(w.as(from), &roomsv1.SendMessageRequest{
		GroupId: group, Epoch: epoch, Message: testkit.MLSMessage(group, epoch, content), Quiet: true,
	})
	return err //nolint:wrapcheck // the test reads the connect error
}

func TestAQuietEntryWakesNoDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "quiet")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")

	if err := w.sendQuiet(group, alice, testkit.ContentApplication); err != nil {
		t.Fatal(err)
	}
	time.Sleep(settle)
	w.wantPushed()

	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("bob-phone")
}

func TestAProposalCannotBeQuiet(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "proposal")

	err := w.sendQuiet(group, alice, testkit.ContentProposal)

	if connect.CodeOf(err) != connect.CodeInvalidArgument {
		t.Fatalf("got %v, want invalid argument", err)
	}
}
