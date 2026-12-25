package rooms_test

import (
	"fmt"
	"testing"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func (w *world) joinAs(who *person, group []byte, key []byte, request byte) error {
	w.t.Helper()
	_, err := w.rooms.RequestJoin(w.as(who), &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: requestID(1), RequestId: requestID(request),
		JoinerAccountId: who.actor.Account, JoinerDeviceKey: key, Mac: make([]byte, 32),
	})
	return err
}

func TestOneAccountCannotFillTheJoinRequestsOfAnInvite(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, mallory := w.register("alice"), w.register("bob"), w.register("mallory")
	group := w.newGroup(alice, "quota")
	w.invite(alice, group)

	madeUp := make([]byte, domain.DeviceIDSize)
	if err := w.joinAs(mallory, group, madeUp, 1); connect.CodeOf(err) != connect.CodePermissionDenied {
		t.Fatalf("a request under a key that is not the caller's: %v, want permission denied", err)
	}

	devices := []*person{mallory}
	for i := range 9 {
		devices = append(devices, w.sibling(mallory, fmt.Sprintf("mallory%d", i)))
	}
	for i, d := range devices {
		if err := w.joinAs(d, group, d.actor.Device(), byte(i)); err != nil {
			t.Fatalf("device %d of the account: %v", i, err)
		}
	}
	w.revoke(mallory, devices[9])
	replacement := w.sibling(mallory, "replacement")
	if err := w.joinAs(replacement, group, replacement.actor.Device(), 100); connect.CodeOf(err) != connect.CodeResourceExhausted {
		t.Fatalf("an account that swaps its devices, over its share of an invite: %v, want resource exhausted", err)
	}

	w.ask(mallory, group, 101)
	w.ask(bob, group, 102)
	w.expectWaiting(alice, 11)
}

func (w *world) revoke(by, lost *person) {
	w.t.Helper()
	link := by.actor.RevokeLink(w.t, lost.actor, by.head+1, by.links[len(by.links)-1])
	if _, err := w.accounts.AppendLink(w.as(by), &identityv1.AppendLinkRequest{
		AccountId: by.actor.Account, SignedLink: testkit.LinkToProto(link),
	}); err != nil {
		w.t.Fatal(err)
	}
	by.head++
	by.links = append(by.links, link.Link)
}
