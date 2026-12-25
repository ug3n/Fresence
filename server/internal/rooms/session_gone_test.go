package rooms_test

import (
	"io"
	"net/http"
	"testing"
	"time"

	"go.uber.org/fx"
	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/durationpb"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

// hold sends the call as p with the body cut short, so the token is already checked and nothing is stored yet.
func (w *world) hold(p *person, method string, msg proto.Message) (finish func() string) {
	w.t.Helper()
	payload, err := protojson.Marshal(msg)
	if err != nil {
		w.t.Fatal(err)
	}
	body, send := io.Pipe()
	req, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost, w.app.URL+"/fresence.rooms.v1.RoomService/"+method, body)
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+p.token)
	answer := make(chan string, 1)
	go func() {
		res, err := http.DefaultClient.Do(req)
		if err != nil {
			answer <- err.Error()
			return
		}
		defer res.Body.Close()
		answer <- res.Status
	}()
	if _, err := send.Write(payload[:10]); err != nil {
		w.t.Fatal(err)
	}
	time.Sleep(500 * time.Millisecond)
	return func() string {
		w.t.Helper()
		if _, err := send.Write(payload[10:]); err != nil {
			w.t.Fatal(err)
		}
		if err := send.Close(); err != nil {
			w.t.Fatal(err)
		}
		return <-answer
	}
}

type ending int

const (
	erased ending = iota
	closed
	revoked
)

func (e ending) String() string {
	return [...]string{"erase", "close", "revoke"}[e]
}

type heldCall struct {
	method string
	// request is built for the caller, a confirmed member of group at epoch 1; other is a member of nothing.
	request func(w *world, caller, other *person, group []byte) proto.Message
}

func expectRefusedAfter(t *testing.T, call heldCall, endings ...ending) {
	t.Helper()
	for _, end := range endings {
		t.Run(end.String(), func(t *testing.T) {
			t.Parallel()
			var eraser identity.AccountEraser
			w := newWorld(t, fx.Populate(&eraser))
			anna, bob := w.register("anna"), w.register("bob")
			phone := w.sibling(anna, "phone")
			anna.head, anna.links = phone.head, phone.links
			group := w.newGroup(anna, "room")
			w.mustCommit(anna, group, 0, []*person{phone}, nil)
			w.clock.Advance(2 * time.Second)
			caller := anna
			if end == revoked {
				caller = phone
			}
			finish := w.hold(caller, call.method, call.request(w, caller, bob, group))

			var err error
			switch end {
			case erased:
				err = eraser.Erase(t.Context(), anna.actor.Account)
			case closed:
				w.closeAccount(anna)
			case revoked:
				link := anna.actor.RevokeLink(t, phone.actor, anna.head+1, anna.links[len(anna.links)-1])
				_, err = w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: anna.actor.Account, SignedLink: testkit.LinkToProto(link)})
			}
			if err != nil {
				t.Fatal(err)
			}

			if status := finish(); status != "401 Unauthorized" {
				t.Fatalf("%s answered %q after the %s, want the answer of an ended session", call.method, status, end)
			}
		})
	}
}

func TestAMessageWhoseBodyEndsAfterItsSessionIsNotStored(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"SendMessage", func(_ *world, _, _ *person, group []byte) proto.Message {
		return &roomsv1.SendMessageRequest{GroupId: group, Epoch: 1, Message: privateMessage(group, 1, mls.ContentApplication)}
	}}, erased, revoked)
}

func TestACommitWhoseBodyEndsAfterItsSessionIsNotStored(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"SendCommit", func(_ *world, _, _ *person, group []byte) proto.Message {
		return &roomsv1.SendCommitRequest{GroupId: group, Epoch: 1, Commit: privateMessage(group, 1, mls.ContentCommit), Meta: &roomsv1.Meta{}}
	}}, erased, revoked)
}

func TestAnInviteWhoseBodyEndsAfterItsSessionIsNotRegistered(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"RegisterInvite", func(_ *world, _, _ *person, group []byte) proto.Message {
		return &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: id16(1), Lifetime: durationpb.New(time.Hour)}
	}}, erased, revoked)
}

func TestAJoinRequestWhoseBodyEndsAfterItsSessionIsNotStored(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"RequestJoin", func(w *world, caller, other *person, _ []byte) proto.Message {
		theirs := w.newGroup(other, "theirs")
		if err := w.registerInvite(other, theirs, id16(1)); err != nil {
			w.t.Fatal(err)
		}
		return &roomsv1.RequestJoinRequest{
			GroupId: theirs, InviteId: id16(1), RequestId: id16(2),
			JoinerAccountId: caller.actor.Account, JoinerDeviceKey: caller.actor.Device(), Mac: make([]byte, 32),
		}
	}}, erased, closed, revoked)
}

func TestAnInviteWhoseRevocationEndsAfterItsSessionIsNotRevoked(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"RevokeInvite", func(w *world, caller, _ *person, group []byte) proto.Message {
		if err := w.registerInvite(caller, group, id16(1)); err != nil {
			w.t.Fatal(err)
		}
		return &roomsv1.RevokeInviteRequest{GroupId: group, InviteId: id16(1)}
	}}, erased, closed, revoked)
}

func TestAJoinRefusalWhoseBodyEndsAfterItsSessionIsNotStored(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"RefuseJoin", func(w *world, caller, other *person, group []byte) proto.Message {
		if err := w.registerInvite(caller, group, id16(1)); err != nil {
			w.t.Fatal(err)
		}
		if err := w.requestJoin(other, group, id16(1), id16(2)); err != nil {
			w.t.Fatal(err)
		}
		return &roomsv1.RefuseJoinRequest{GroupId: group, InviteId: id16(1), RequestId: id16(2)}
	}}, erased, closed, revoked)
}

func TestAWelcomeAckWhoseBodyEndsAfterItsSessionJoinsNothing(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"AckWelcomes", func(w *world, caller, other *person, _ []byte) proto.Message {
		theirs := w.newGroup(other, "theirs")
		w.mustCommitUnjoined(other, theirs, 0, []*person{caller}, nil)
		got, err := w.rooms.GetWelcomes(w.as(caller), &roomsv1.GetWelcomesRequest{})
		if err != nil {
			w.t.Fatal(err)
		}
		return &roomsv1.AckWelcomesRequest{JoinedIds: []uint64{got.GetWelcomes()[0].GetId()}}
	}}, erased, closed, revoked)
}

func TestAGroupWhoseBodyEndsAfterItsSessionIsNotCreated(t *testing.T) {
	t.Parallel()
	expectRefusedAfter(t, heldCall{"CreateGroup", func(_ *world, _, _ *person, _ []byte) proto.Message {
		return &roomsv1.CreateGroupRequest{GroupId: groupID("late")}
	}}, erased, closed, revoked)
}
