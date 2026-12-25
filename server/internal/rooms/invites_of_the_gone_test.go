package rooms_test

import (
	"testing"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestAJoinerIsRefusedWhenTheInviterIsGone(t *testing.T) {
	t.Parallel()
	for _, end := range []ending{erased, closed, revoked} {
		t.Run(end.String(), func(t *testing.T) {
			t.Parallel()
			var eraser identity.AccountEraser
			w := newWorld(t, fx.Populate(&eraser))
			anna, bob, carol := w.register("anna"), w.register("bob"), w.register("carol")
			phone := w.sibling(anna, "phone")
			anna.head, anna.links = phone.head, phone.links
			group := w.newGroup(bob, "room")
			w.mustCommit(bob, group, 0, []*person{anna, phone}, nil)
			w.invite(phone, group)
			w.ask(carol, group, 1)

			var err error
			switch end {
			case erased:
				err = eraser.Erase(t.Context(), anna.actor.Account)
			case closed:
				w.closeAccount(anna)
			case revoked:
				w.revoke(anna, phone)
			}
			if err != nil {
				t.Fatal(err)
			}

			platformtest.Eventually(t, "the waiting request to be refused", func() bool {
				got, err := w.rooms.GetWelcomes(w.as(carol), &roomsv1.GetWelcomesRequest{})
				return err == nil && len(got.GetRefusals()) == 1
			})
			w.expectRefusals(carol, group, 1)
			platformtest.Expect(t, w.requestJoin(carol, group, requestID(1), requestID(2)), connect.CodeNotFound, "invite_not_found")
		})
	}
}

func TestAnInviteOfAnAccountThatLeftTakesNoRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "room")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.invite(bob, group)
	w.mustCommit(alice, group, 1, nil, []*person{bob})

	platformtest.Expect(t, w.requestJoin(carol, group, requestID(1), requestID(1)), connect.CodeNotFound, "invite_not_found")
}

func TestTheRequestsOfAClosedAccountStopWaiting(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "room")
	w.invite(alice, group)
	w.ask(bob, group, 1)
	w.ask(carol, group, 2)

	w.closeAccount(bob)

	platformtest.Eventually(t, "the request of the closed account to go", func() bool {
		got, err := w.rooms.ListJoinRequests(w.as(alice), &roomsv1.ListJoinRequestsRequest{})
		return err == nil && len(got.GetRequests()) == 1
	})
}
