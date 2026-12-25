package rooms_test

import (
	"testing"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform/faultinject"
)

func faultWorld(t *testing.T) (*world, *faultinject.Injector) {
	t.Helper()
	var injector *faultinject.Injector
	w := newWorld(t, faultinject.Module, fx.Populate(&injector))
	return w, injector
}

func TestLostSendCommitReplyLeavesTheCommitInTheLog(t *testing.T) {
	t.Parallel()
	w, injector := faultWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "lost-reply")
	if err := injector.Arm(faultinject.Fault{Procedure: "SendCommit", Kind: faultinject.ReplyLost}); err != nil {
		t.Fatal(err)
	}

	_, err := w.commit(alice, group, 0, nil, nil)
	if connect.CodeOf(err) != connect.CodeUnavailable {
		t.Fatalf("SendCommit error = %v, want unavailable", err)
	}

	log, err := w.log(alice, group, 0)
	if err != nil {
		t.Fatal(err)
	}
	if len(log.GetEntries()) != 1 || log.GetEpoch() != 1 {
		t.Fatalf("log has %d entries at epoch %d, want the stored commit alone at epoch 1", len(log.GetEntries()), log.GetEpoch())
	}
	if _, err := w.commit(alice, group, 1, nil, nil); err != nil {
		t.Fatalf("the fault fired more than once: %v", err)
	}
}

func TestCutGetLogPageEndsAtAnEntryBoundary(t *testing.T) {
	t.Parallel()
	w, injector := faultWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "cut-page")
	w.mustCommit(alice, group, 0, nil, nil)
	w.mustCommit(alice, group, 1, nil, nil)
	w.mustCommit(alice, group, 2, nil, nil)
	if err := injector.Arm(faultinject.Fault{Procedure: "GetLog", Kind: faultinject.CutPage, Keep: 2}); err != nil {
		t.Fatal(err)
	}

	cut, err := w.log(alice, group, 0)
	if err != nil {
		t.Fatal(err)
	}
	if len(cut.GetEntries()) != 2 || cut.GetHeadSeq() <= cut.GetEntries()[1].GetSeq() {
		t.Fatalf("cut page has %d entries, head %d; want 2 whole entries below the head", len(cut.GetEntries()), cut.GetHeadSeq())
	}

	rest, err := w.log(alice, group, cut.GetEntries()[1].GetSeq())
	if err != nil {
		t.Fatal(err)
	}
	if len(rest.GetEntries()) != 1 || rest.GetEntries()[0].GetSeq() != cut.GetHeadSeq() {
		t.Fatalf("next page = %d entries, want the one entry after the cut", len(rest.GetEntries()))
	}
}
