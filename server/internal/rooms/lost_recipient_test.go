package rooms_test

import (
	"testing"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func TestWelcomesOfALostRecipientDoNotStayPending(t *testing.T) {
	t.Parallel()
	w := newCappedWorld(t, rooms.Tuning{SenderWelcomeBytes: int64(len("welcome"))})
	anna, bob, carol, mallory := w.register("anna"), w.register("bob"), w.register("carol"), w.register("mallory")
	lost := w.sibling(anna, "lost")
	anna.head, anna.links = lost.head, lost.links
	group := w.newGroup(mallory, "room")
	w.mustCommitUnjoined(mallory, group, 0, []*person{lost}, nil)
	_, err := w.commit(mallory, group, 1, []*person{bob}, nil)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "welcome_quota")

	link := anna.actor.RevokeLink(t, lost.actor, anna.head+1, anna.links[len(anna.links)-1])
	if _, err := w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(link)}); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the Welcome of the revoked device to go", func() bool {
		_, err := w.commit(mallory, group, 1, []*person{bob}, nil)
		return err == nil
	})

	w.closeAccount(bob)
	platformtest.Eventually(t, "the Welcome of the closed account to go", func() bool {
		_, err := w.commit(mallory, group, 2, []*person{carol}, nil)
		return err == nil
	})
}
