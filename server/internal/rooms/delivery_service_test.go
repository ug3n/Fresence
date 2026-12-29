package rooms_test

import (
	"strconv"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"google.golang.org/protobuf/types/known/durationpb"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func TestCommitMovesEpochAndSeq(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g1")

	res, err := w.commit(alice, group, 0, []*person{bob}, nil)
	if err != nil {
		t.Fatal(err)
	}
	if res.GetSeq() != 1 || res.GetEpoch() != 1 {
		t.Fatalf("commit at epoch 0 gave seq %d epoch %d, want 1 and 1", res.GetSeq(), res.GetEpoch())
	}
	msg, err := w.send(alice, group, 1, mls.ContentApplication)
	if err != nil {
		t.Fatal(err)
	}
	if msg.GetSeq() != 2 {
		t.Fatalf("message seq %d, want 2: seq is one counter for the group", msg.GetSeq())
	}
	log, err := w.log(bob, group, 0)
	if err != nil {
		t.Fatal(err)
	}
	if len(log.GetEntries()) != 2 || log.GetEpoch() != 1 || log.GetHeadSeq() != 2 {
		t.Fatalf("log %v epoch %d head %d, want two entries, epoch 1, head 2", log.GetEntries(), log.GetEpoch(), log.GetHeadSeq())
	}
}

func TestCommitInsideTheGapIsRateLimitedWithRetryAfterAndPassesAfterIt(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "gap")
	w.mustCommit(alice, group, 0, nil, nil)

	w.clock.Advance(400 * time.Millisecond)
	_, err := w.commitNow(alice, group, 1, nil, nil)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	if got, _ := strconv.Atoi(platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]); got < 590 || got > 600 {
		t.Fatalf("retry_after_ms = %d, want about 600", got)
	}

	w.clock.Advance(600 * time.Millisecond)
	if _, err := w.commitNow(alice, group, 1, nil, nil); err != nil {
		t.Fatalf("commit after the gap: %v", err)
	}
}

func TestSecondCommitAtTheSameEpochLosesWithEpochMoved(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g2")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	_, err := w.commit(bob, group, 0, []*person{carol}, nil)
	platformtest.Expect(t, err, connect.CodeAborted, "epoch_moved")
}

func TestResendOfAStoredCommitByItsDeviceReturnsTheOriginalResult(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g2s")
	first, err := w.commit(alice, group, 0, []*person{bob}, nil)
	if err != nil {
		t.Fatal(err)
	}

	w.ackWelcomes(bob, true)

	again, err := w.commit(alice, group, 0, []*person{bob}, nil)
	if err != nil {
		t.Fatalf("resend of the stored commit: %v", err)
	}
	if again.GetSeq() != first.GetSeq() || again.GetEpoch() != first.GetEpoch() {
		t.Fatalf("resend gave seq %d epoch %d, want the original %d and %d", again.GetSeq(), again.GetEpoch(), first.GetSeq(), first.GetEpoch())
	}
	log, err := w.log(alice, group, 0)
	if err != nil || len(log.GetEntries()) != 1 {
		t.Fatalf("log %v, %v: a resend must not append", log.GetEntries(), err)
	}
	_, err = w.commit(bob, group, 0, []*person{carol}, nil)
	platformtest.Expect(t, err, connect.CodeAborted, "epoch_moved")
}

func TestRaceOfTwoCommitsForOneEpochHasOneWinner(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g2r")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.clock.Advance(2 * time.Second)

	errs := make(chan error, 2)
	for _, p := range []*person{alice, bob} {
		go func() {
			_, err := w.rooms.SendCommit(w.as(p), &roomsv1.SendCommitRequest{
				GroupId: group, Epoch: 1, Commit: privateMessage(group, 1, mls.ContentCommit),
				Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{carol.ref()}},
				Welcomes: []*roomsv1.WelcomeSend{{To: carol.ref(), KeyPackageRef: []byte("kp"), Welcome: []byte("w")}},
			})
			errs <- err
		}()
	}
	var failed int
	for range 2 {
		if err := <-errs; err != nil {
			platformtest.Expect(t, err, connect.CodeAborted, "epoch_moved")
			failed++
		}
	}
	if failed != 1 {
		t.Fatalf("%d of 2 racing commits failed, want exactly 1", failed)
	}
	got, err := w.rooms.GetWelcomes(w.as(carol), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if len(got.GetWelcomes()) != 1 {
		t.Fatalf("carol holds %d welcomes, want only the winner's", len(got.GetWelcomes()))
	}
}

func (w *world) sendHavingRead(p *person, group []byte, epoch, readSeq uint64) (*roomsv1.SendMessageResponse, error) {
	w.t.Helper()
	return w.rooms.SendMessage(w.as(p), &roomsv1.SendMessageRequest{
		GroupId: group, Epoch: epoch, Message: privateMessage(group, epoch, mls.ContentApplication), ReadSeq: &readSeq,
	})
}

func (w *world) accountGroupOfTwo(desktop, phone *person) ([]byte, uint64) {
	w.t.Helper()
	group := w.createAccountGroup(desktop)
	w.mustCommit(desktop, group, 0, []*person{phone}, nil)
	return group, w.mustLog(phone, group).GetHeadSeq()
}

func TestAnEditDoesNotOverwriteTheEditOfASiblingItHasNotRead(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	desktop := w.register("alice")
	phone := w.sibling(desktop, "phone")
	group, read := w.accountGroupOfTwo(desktop, phone)
	sibling, err := w.sendHavingRead(desktop, group, 1, read)
	if err != nil {
		t.Fatal(err)
	}

	_, err = w.sendHavingRead(phone, group, 1, read)

	platformtest.Expect(t, err, connect.CodeAborted, "log_moved")
	if head := w.mustLog(phone, group).GetHeadSeq(); head != sibling.GetSeq() {
		t.Fatalf("the log head is %d after the refusal, want %d", head, sibling.GetSeq())
	}
	if _, err := w.sendHavingRead(phone, group, 1, sibling.GetSeq()); err != nil {
		t.Fatalf("the edit made again over the sibling's is refused: %v", err)
	}
}

func TestRaceOfTwoEditsOverOneReadHasOneWinner(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	desktop := w.register("alice")
	phone := w.sibling(desktop, "phone")
	group, read := w.accountGroupOfTwo(desktop, phone)

	errs := make(chan error, 2)
	for _, p := range []*person{desktop, phone} {
		go func() {
			_, err := w.sendHavingRead(p, group, 1, read)
			errs <- err
		}()
	}
	var refused int
	for range 2 {
		if err := <-errs; err != nil {
			platformtest.Expect(t, err, connect.CodeAborted, "log_moved")
			refused++
		}
	}
	if refused != 1 {
		t.Fatalf("%d of 2 racing edits were refused, want exactly 1", refused)
	}
}

func TestOnlyUnreadMessagesOfOtherDevicesRefuseAnEdit(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	desktop := w.register("alice")
	phone, tablet := w.sibling(desktop, "phone"), w.sibling(desktop, "tablet")
	group, read := w.accountGroupOfTwo(desktop, phone)

	if _, err := w.sendHavingRead(phone, group, 1, read); err != nil {
		t.Fatal(err)
	}
	if _, err := w.sendHavingRead(phone, group, 1, read); err != nil {
		t.Fatalf("the device's own message refuses its next one: %v", err)
	}
	if _, err := w.send(desktop, group, 1, mls.ContentProposal); err != nil {
		t.Fatal(err)
	}
	w.mustCommit(desktop, group, 1, []*person{tablet}, nil)
	if _, err := w.sendHavingRead(phone, group, 2, read); err != nil {
		t.Fatalf("a proposal and a commit of a sibling refuse an edit: %v", err)
	}
	if _, err := w.send(desktop, group, 2, mls.ContentApplication); err != nil {
		t.Fatalf("a message that names no read position is refused: %v", err)
	}
	_, err := w.sendHavingRead(phone, group, 1, read)
	platformtest.Expect(t, err, connect.CodeAborted, "epoch_moved")
}

func TestMemberCannotRouteAnOutsiderWithoutAWelcomeForThem(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, mallory := w.register("alice"), w.register("bob"), w.register("mallory")
	group := w.newGroup(alice, "g2o")
	w.clock.Advance(2 * time.Second)
	_, err := w.rooms.SendCommit(w.as(alice), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 0, Commit: privateMessage(group, 0, mls.ContentCommit),
		Meta: &roomsv1.Meta{Added: []*roomsv1.DeviceRef{bob.ref(), mallory.ref()}},
		Welcomes: []*roomsv1.WelcomeSend{
			{To: bob.ref(), KeyPackageRef: []byte("kp-bob"), Welcome: []byte("welcome")},
		},
	})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	if _, err := w.send(mallory, group, 0, mls.ContentApplication); err == nil {
		t.Fatal("an account routed without a welcome writes into the log")
	}
}

func TestWelcomeForADeviceTheCommitDoesNotAddIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g2w")
	w.clock.Advance(2 * time.Second)
	_, err := w.rooms.SendCommit(w.as(alice), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 0, Commit: privateMessage(group, 0, mls.ContentCommit), Meta: &roomsv1.Meta{},
		Welcomes: []*roomsv1.WelcomeSend{
			{To: bob.ref(), KeyPackageRef: []byte("kp-bob"), Welcome: []byte("welcome")},
		},
	})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	got, err := w.rooms.GetWelcomes(w.as(bob), &roomsv1.GetWelcomesRequest{})
	if err != nil || len(got.GetWelcomes()) != 0 {
		t.Fatalf("bob holds welcomes %v, err %v, of a refused commit", got.GetWelcomes(), err)
	}
}

func TestCommitRemovingEveryOtherAccountKeepsGroupAndTheirFetchAccess(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g2s")
	w.mustCommit(alice, group, 0, []*person{bob, carol}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob, carol})

	for _, p := range []*person{alice, bob, carol} {
		log, err := w.log(p, group, 0)
		if err != nil || len(log.GetEntries()) != 2 || log.GetEpoch() != 2 {
			t.Fatalf("log %v epoch %d, %v, want both commits and epoch 2", log.GetEntries(), log.GetEpoch(), err)
		}
	}
	if _, err := w.send(alice, group, 2, mls.ContentApplication); err != nil {
		t.Fatal(err)
	}
}

func TestMessageOfAStaleEpochGetsEpochMoved(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g3")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	_, err := w.send(bob, group, 0, mls.ContentApplication)
	platformtest.Expect(t, err, connect.CodeAborted, "epoch_moved")
}

func TestHeaderEpochMustMatchTheCallAndTheGroup(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g4")

	_, err := w.rooms.SendMessage(w.as(alice), &roomsv1.SendMessageRequest{GroupId: group, Epoch: 0, Message: privateMessage(group, 1, mls.ContentApplication)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	_, err = w.rooms.SendMessage(w.as(alice), &roomsv1.SendMessageRequest{GroupId: group, Epoch: 0, Message: privateMessage(groupID("other"), 0, mls.ContentApplication)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	_, err = w.rooms.SendMessage(w.as(alice), &roomsv1.SendMessageRequest{GroupId: group, Epoch: 0, Message: privateMessage(group, 0, mls.ContentCommit)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
}

func TestProposalsStayInTheLogBeforeTheirCommitAndAreCapped(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g5")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	for range 10 {
		if _, err := w.send(bob, group, 1, mls.ContentProposal); err != nil {
			t.Fatal(err)
		}
	}
	_, err := w.send(bob, group, 1, mls.ContentProposal)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "proposal_quota")
	if _, err := w.send(alice, group, 1, mls.ContentProposal); err != nil {
		t.Fatalf("the cap is per device: %v", err)
	}

	w.mustCommit(alice, group, 1, nil, nil)
	log, err := w.log(bob, group, 1)
	if err != nil {
		t.Fatal(err)
	}
	entries := log.GetEntries()
	if len(entries) != 12 {
		t.Fatalf("%d entries after the first commit, want 11 proposals and the commit", len(entries))
	}
	last := entries[len(entries)-1]
	if last.GetKind() != roomsv1.EntryKind_ENTRY_KIND_COMMIT || last.GetEpoch() != 1 {
		t.Fatalf("last entry %v, want the commit of epoch 1 after its proposals", last)
	}
	if _, err := w.send(bob, group, 2, mls.ContentProposal); err != nil {
		t.Fatalf("the cap restarts with the epoch: %v", err)
	}
}

func TestWelcomeExistsOnlyWithAnAcceptedCommit(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g6")
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)
	welcomes := func(p *person) []*roomsv1.PendingWelcome {
		got, err := w.rooms.GetWelcomes(w.as(p), &roomsv1.GetWelcomesRequest{})
		if err != nil {
			t.Fatal(err)
		}
		return got.GetWelcomes()
	}

	got := welcomes(bob)
	if len(got) != 1 || string(got[0].GetGroupId()) != string(group) {
		t.Fatalf("bob welcomes %v, want one for the group", got)
	}
	ack := &roomsv1.AckWelcomesRequest{JoinedIds: []uint64{got[0].GetId()}}
	if _, err := w.rooms.AckWelcomes(w.as(bob), ack); err != nil {
		t.Fatal(err)
	}
	if len(welcomes(bob)) != 0 {
		t.Fatal("an acked welcome came back")
	}

	if _, err := w.commit(bob, group, 0, []*person{carol}, nil); err == nil {
		t.Fatal("a commit at a spent epoch was accepted")
	}
	if n := len(welcomes(carol)); n != 0 {
		t.Fatalf("carol holds %d welcomes of a refused commit", n)
	}
}

func TestRemovedAccountKeepsFetchAccessButCannotSend(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, mallory := w.register("alice"), w.register("bob"), w.register("mallory")
	group := w.newGroup(alice, "g7")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob})

	log, err := w.log(bob, group, 0)
	if err != nil {
		t.Fatalf("a removed account must still fetch the commit that removes it: %v", err)
	}
	if len(log.GetEntries()) != 2 {
		t.Fatalf("bob sees %d entries, want 2", len(log.GetEntries()))
	}
	_, err = w.send(bob, group, 2, mls.ContentApplication)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")
	_, err = w.log(mallory, group, 0)
	platformtest.Expect(t, err, connect.CodeNotFound, "group_not_found")
}

func TestRoomsListEveryGroupTheAccountMayFetch(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g8")
	list := func(p *person) int {
		res, err := w.rooms.ListRooms(w.as(p), &roomsv1.ListRoomsRequest{})
		if err != nil {
			t.Fatal(err)
		}
		return len(res.GetRooms())
	}
	if list(alice) != 1 || list(bob) != 0 {
		t.Fatal("only the creator is routed after CreateGroup")
	}
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	if list(bob) != 1 {
		t.Fatal("bob is routed after the commit that adds him")
	}
	w.mustCommit(alice, group, 1, nil, []*person{bob})
	if list(bob) != 1 {
		t.Fatal("a removed account must still list the group to fetch the commit that removes it")
	}
}

func TestCreatingTheSameGroupTwiceIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g9")
	_, err := w.rooms.CreateGroup(w.as(bob), &roomsv1.CreateGroupRequest{GroupId: group})
	platformtest.Expect(t, err, connect.CodeAlreadyExists, "group_exists")
}

func TestInviteRegistryAndJoinRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g10")
	invite := make([]byte, 16)
	invite[0] = 1
	register := &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour)}

	_, err := w.rooms.RegisterInvite(w.as(bob), register)
	platformtest.Expect(t, err, connect.CodeNotFound, "group_not_found")
	if _, err := w.rooms.RegisterInvite(w.as(alice), register); err != nil {
		t.Fatal(err)
	}

	join := &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: invite, RequestId: make([]byte, 16),
		JoinerAccountId: bob.actor.Account, JoinerDeviceId: bob.actor.Device(), Mac: make([]byte, 32), CopyBroken: true,
	}
	if _, err := w.rooms.RequestJoin(w.as(bob), join); err != nil {
		t.Fatal(err)
	}
	_, err = w.rooms.RequestJoin(w.as(carol), join)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "malformed")

	pending, err := w.rooms.ListJoinRequests(w.as(alice), &roomsv1.ListJoinRequestsRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if len(pending.GetRequests()) != 1 || string(pending.GetRequests()[0].GetJoinerAccountId()) != string(bob.actor.Account) {
		t.Fatalf("alice sees %v, want bob's request", pending.GetRequests())
	}
	if !pending.GetRequests()[0].GetCopyBroken() {
		t.Fatal("the inviter is not told that the joiner's copy is broken")
	}
	stranger, err := w.rooms.ListJoinRequests(w.as(carol), &roomsv1.ListJoinRequestsRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if len(stranger.GetRequests()) != 0 {
		t.Fatal("a device that did not register the invite sees its requests")
	}

	if _, err := w.rooms.RevokeInvite(w.as(alice), &roomsv1.RevokeInviteRequest{GroupId: group, InviteId: invite}); err != nil {
		t.Fatal(err)
	}
	join.RequestId = append(make([]byte, 15), 2)
	join.JoinerAccountId, join.JoinerDeviceId = carol.actor.Account, carol.actor.Device()
	_, err = w.rooms.RequestJoin(w.as(carol), join)
	platformtest.Expect(t, err, connect.CodeNotFound, "invite_not_found")
}

func TestANewJoinRequestReplacesTheEarlierOneOfTheSameDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "g11")
	request := func(who *person, n byte) {
		t.Helper()
		id := append(make([]byte, 15), n)
		if _, err := w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: id, Lifetime: durationpb.New(time.Hour)}); err != nil {
			t.Fatal(err)
		}
		if _, err := w.rooms.RequestJoin(w.as(who), &roomsv1.RequestJoinRequest{
			GroupId: group, InviteId: id, RequestId: id,
			JoinerAccountId: who.actor.Account, JoinerDeviceId: who.actor.Device(), Mac: make([]byte, 32),
		}); err != nil {
			t.Fatal(err)
		}
	}

	request(bob, 1)
	request(carol, 2)
	request(bob, 3)

	pending, err := w.rooms.ListJoinRequests(w.as(alice), &roomsv1.ListJoinRequestsRequest{})
	if err != nil {
		t.Fatal(err)
	}
	var invites []byte
	for _, r := range pending.GetRequests() {
		invites = append(invites, r.GetInviteId()[15])
	}
	if string(invites) != string([]byte{2, 3}) {
		t.Fatalf("pending invites %v, want carol's 2 and bob's newest 3", invites)
	}
}

func TestExpiredInviteTakesNoRequests(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g11")
	invite := make([]byte, 16)
	invite[0] = 7
	if _, err := w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Minute)}); err != nil {
		t.Fatal(err)
	}
	w.clock.Advance(2 * time.Minute)
	w.signIn(bob)
	_, err := w.rooms.RequestJoin(w.as(bob), &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: invite, RequestId: make([]byte, 16),
		JoinerAccountId: bob.actor.Account, JoinerDeviceId: bob.actor.Device(), Mac: make([]byte, 32),
	})
	platformtest.Expect(t, err, connect.CodeNotFound, "invite_not_found")
}

func TestRepeatedRegisterInviteAnswersTheStoredExpiry(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g13")
	invite := make([]byte, 16)
	invite[0] = 9
	register := &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour)}
	first, err := w.rooms.RegisterInvite(w.as(alice), register)
	if err != nil {
		t.Fatal(err)
	}
	w.clock.Advance(time.Minute)
	repeated, err := w.rooms.RegisterInvite(w.as(alice), register)
	if err != nil {
		t.Fatal(err)
	}
	if got, want := repeated.GetExpiresAt().AsTime(), first.GetExpiresAt().AsTime().Truncate(time.Microsecond); !got.Equal(want) {
		t.Fatalf("a repeated registration answers %s, the invite expires at %s", got, want)
	}
}

func TestInviteQuotaPerDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g12")
	register := func(i byte) error {
		invite := make([]byte, 16)
		invite[0] = i
		_, err := w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour)})
		return err
	}
	for i := range byte(20) {
		if err := register(i + 1); err != nil {
			t.Fatal(err)
		}
	}
	platformtest.Expect(t, register(100), connect.CodeResourceExhausted, "invite_quota")
	platformtest.Expect(t, register(100), connect.CodeResourceExhausted, "invite_quota")
}

func TestRepeatedRegisterInviteAtTheQuotaIsNotRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g14")
	register := func(i byte) (*roomsv1.RegisterInviteResponse, error) {
		invite := make([]byte, 16)
		invite[0] = i
		return w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour)})
	}
	var last *roomsv1.RegisterInviteResponse
	for i := range byte(20) {
		res, err := register(i + 1)
		if err != nil {
			t.Fatal(err)
		}
		last = res
	}
	w.clock.Advance(time.Minute)
	repeated, err := register(20)
	if err != nil {
		t.Fatalf("a repeat that stores nothing is refused: %v", err)
	}
	if got, want := repeated.GetExpiresAt().AsTime(), last.GetExpiresAt().AsTime().Truncate(time.Microsecond); !got.Equal(want) {
		t.Fatalf("a repeated registration answers %s, the invite expires at %s", got, want)
	}
}

func TestLogAndWelcomesExpireAfterNinetyDaysButTheGroupStays(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g13")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	w.clock.Advance(91 * 24 * time.Hour)
	if err := w.janitor.Sweep(t.Context()); err != nil {
		t.Fatal(err)
	}
	w.signIn(alice)
	w.signIn(bob)

	log, err := w.log(alice, group, 0)
	if err != nil {
		t.Fatalf("the group record must outlive its log: %v", err)
	}
	if len(log.GetEntries()) != 0 || log.GetEpoch() != 1 || log.GetHeadSeq() != 1 {
		t.Fatalf("log %v epoch %d head %d, want no entries and the head kept", log.GetEntries(), log.GetEpoch(), log.GetHeadSeq())
	}
	welcomes, err := w.rooms.GetWelcomes(w.as(bob), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if len(welcomes.GetWelcomes()) != 0 {
		t.Fatal("a welcome outlived 90 days")
	}
	if _, err := w.send(alice, group, 1, mls.ContentApplication); err != nil {
		t.Fatalf("an expired log must not stop the group: %v", err)
	}
	if n, err := w.census.CountRooms(t.Context()); err != nil || n != 1 {
		t.Fatalf("census %d, %v, want 1 group", n, err)
	}
}

func TestSweepRemovesABacklogLongerThanOneChunk(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.createAccountGroup(alice)
	if err := w.messages(alice, group, 2*domain.SweepChunk+1); err != nil {
		t.Fatal(err)
	}

	w.expireLogs()
	w.signIn(alice)

	log, err := w.log(alice, group, 0)
	if err != nil || len(log.GetEntries()) != 0 {
		t.Fatalf("%d entries, %v, want the whole backlog swept", len(log.GetEntries()), err)
	}
}

func TestEntriesYoungerThanNinetyDaysSurviveTheSweep(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g14")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.clock.Advance(89 * 24 * time.Hour)
	if err := w.janitor.Sweep(t.Context()); err != nil {
		t.Fatal(err)
	}
	w.signIn(bob)
	log, err := w.log(bob, group, 0)
	if err != nil || len(log.GetEntries()) != 1 {
		t.Fatalf("log %v, %v, want the commit kept", log.GetEntries(), err)
	}
}

func TestInviteWithTheDefaultMaximumLifetimeIsAcceptedWhateverTheClientClockSays(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g13")
	invite := make([]byte, 16)
	invite[0] = 9
	res, err := w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(30 * 24 * time.Hour)})
	if err != nil {
		t.Fatal(err)
	}
	if want := w.clock.Now().Add(30 * 24 * time.Hour); !res.GetExpiresAt().AsTime().Equal(want) {
		t.Fatalf("expires_at = %v, want server now + lifetime = %v", res.GetExpiresAt().AsTime(), want)
	}
}

func TestRemovedDeviceReadingPastItsRemovalIsToldItWasRemoved(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob1 := w.register("alice"), w.register("bob")
	bob2 := w.sibling(bob1, "bob-second")
	group := w.newGroup(alice, "g16")
	w.mustCommit(alice, group, 0, []*person{bob1, bob2}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob1})

	if _, err := w.log(bob1, group, 0); err != nil {
		t.Fatalf("the removed device reads up to its removal: %v", err)
	}
	_, err := w.log(bob1, group, 2)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")
	if _, err := w.log(bob2, group, 2); err != nil {
		t.Fatalf("the account's other device keeps reading: %v", err)
	}
}

func TestRemovedDeviceOfAnActiveAccountCannotCommitOrSend(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob1 := w.register("alice"), w.register("bob")
	bob2 := w.sibling(bob1, "bob-second")
	group := w.newGroup(alice, "g15")
	w.mustCommit(alice, group, 0, []*person{bob1, bob2}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob1})

	_, err := w.send(bob1, group, 2, mls.ContentApplication)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")
	_, err = w.commit(bob1, group, 2, nil, nil)
	platformtest.Expect(t, err, connect.CodePermissionDenied, "device_removed")
	if _, err := w.send(bob2, group, 2, mls.ContentApplication); err != nil {
		t.Fatalf("the account's other device stays routed: %v", err)
	}
}

func TestRemovedAccountIsNotInTheDirectoryRoomsOfOtherContexts(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g16")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob})

	ids, err := directory.RoomIDs(t.Context(), bob.actor.Account)
	if err != nil {
		t.Fatal(err)
	}
	if len(ids) != 0 {
		t.Fatalf("a removed account still has %d rooms for presence and relays, want 0", len(ids))
	}
}

func TestClosedAccountLeavesTheRoutesOfItsGroups(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "g17")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	w.closeAccount(bob)

	members, err := directory.Members(t.Context(), group)
	if err != nil {
		t.Fatal(err)
	}
	if len(members) != 1 {
		t.Fatalf("a closed account is still routed to its group: %d members, want 1", len(members))
	}
	ids, err := directory.RoomIDs(t.Context(), bob.actor.Account)
	if err != nil {
		t.Fatal(err)
	}
	if len(ids) != 0 {
		t.Fatalf("a closed account still has %d rooms, want 0", len(ids))
	}
}

func TestInviteLifetimeBeyondTheMaximumOrNotPositiveIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "g14")
	for i, lifetime := range []time.Duration{30*24*time.Hour + time.Second, 0, -time.Hour} {
		invite := make([]byte, 16)
		invite[0] = byte(i + 1)
		_, err := w.rooms.RegisterInvite(w.as(alice), &roomsv1.RegisterInviteRequest{GroupId: group, InviteId: invite, Lifetime: durationpb.New(lifetime)})
		platformtest.Expect(t, err, connect.CodeInvalidArgument, "malformed")
	}
}

func TestMemberCannotSubscribeAnOutsiderToTheGroupsPresence(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t1")
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)

	members, err := directory.Members(t.Context(), group)
	if err != nil || len(members) != 1 {
		t.Fatalf("members %d, %v: a dummy Welcome made the invitee visible", len(members), err)
	}
	ids, err := directory.RoomIDs(t.Context(), bob.actor.Account)
	if err != nil || len(ids) != 0 {
		t.Fatalf("rooms of the invitee %d, %v, want 0 before it joins", len(ids), err)
	}
	shares, err := directory.SharesRoom(t.Context(), alice.actor.Account, bob.actor.Account)
	if err != nil || shares {
		t.Fatalf("shares a room %v, %v, want false before the invitee joins", shares, err)
	}
	if _, err := w.send(bob, group, 1, mls.ContentApplication); err == nil {
		t.Fatal("a device that never joined writes into the log")
	}
	if _, err := w.log(bob, group, 0); err != nil {
		t.Fatalf("the invitee fetches the log to join: %v", err)
	}
}

func TestJoinedAckMakesTheInviteeAMember(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t2")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)

	ok, err := directory.IsMember(t.Context(), group, bob.actor.Account)
	if err != nil || !ok {
		t.Fatalf("member %v, %v, want true after the joined ack", ok, err)
	}
	if _, err := w.send(bob, group, 1, mls.ContentApplication); err != nil {
		t.Fatalf("a joined device writes: %v", err)
	}
}

func TestRejectedWelcomeAckRemovesThePendingRoute(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t3")
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)

	w.ackWelcomes(bob, false)

	if _, err := w.log(bob, group, 0); err == nil {
		t.Fatal("a rejected invitee still has a route")
	}
	if w.roomCount(bob) != 0 {
		t.Fatal("a rejected invitee lists the group")
	}
}

func (w *world) inviteWith(from *person, label string, to *person, welcome []byte) error {
	w.t.Helper()
	group := w.newGroup(from, label)
	w.clock.Advance(2 * time.Second)
	_, err := w.rooms.SendCommit(w.as(from), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 0, Commit: privateMessage(group, 0, mls.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{to.ref()}},
		Welcomes: []*roomsv1.WelcomeSend{{To: to.ref(), KeyPackageRef: []byte("kp"), Welcome: welcome}},
	})
	return err
}

func TestOneSenderCannotFillThePendingWelcomeSlotsOfADevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	for i := range 8 {
		if err := w.inviteWith(alice, "share"+strconv.Itoa(i), bob, []byte("welcome")); err != nil {
			t.Fatal(err)
		}
	}

	platformtest.Expect(t, w.inviteWith(alice, "share-over", bob, []byte("welcome")), connect.CodeResourceExhausted, "welcome_quota")
	if err := w.inviteWith(carol, "share-other", bob, []byte("welcome")); err != nil {
		t.Fatalf("another sender is blocked by alice's dummies: %v", err)
	}
}

func TestPendingWelcomesOfADeviceAreCappedInBytes(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	senders := []*person{w.register("s0"), w.register("s1"), w.register("s2"), w.register("s3")}
	w.befriend(bob, senders...)
	big := make([]byte, 320<<10)
	var refused error
	count := 0
	for i := range 7 {
		for j, s := range senders {
			if refused != nil {
				break
			}
			refused = w.inviteWith(s, "bytes"+strconv.Itoa(i)+"-"+strconv.Itoa(j), bob, big)
			count++
		}
	}

	platformtest.Expect(t, refused, connect.CodeResourceExhausted, "welcome_quota")
	if want := (8<<20)/(320<<10) + 1; count != want {
		t.Fatalf("refused at Welcome %d, want %d", count, want)
	}
}

func TestAckCannotConfirmAnotherDevicesRoute(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob, mallory := w.register("alice"), w.register("bob"), w.register("mallory")
	group := w.newGroup(alice, "t4")
	w.mustCommitUnjoined(alice, group, 0, []*person{bob}, nil)
	got, err := w.rooms.GetWelcomes(w.as(bob), &roomsv1.GetWelcomesRequest{})
	if err != nil || len(got.GetWelcomes()) != 1 {
		t.Fatalf("bob welcomes %v, %v", got.GetWelcomes(), err)
	}

	ack := &roomsv1.AckWelcomesRequest{JoinedIds: []uint64{got.GetWelcomes()[0].GetId()}}
	if _, err := w.rooms.AckWelcomes(w.as(mallory), ack); err != nil {
		t.Fatal(err)
	}

	ok, err := directory.IsMember(t.Context(), group, bob.actor.Account)
	if err != nil || ok {
		t.Fatalf("bob is a member %v, %v, after an ack from another device", ok, err)
	}
	if n := len(w.pendingWelcomes(bob)); n != 1 {
		t.Fatalf("bob holds %d welcomes, want his own untouched", n)
	}
}

func (w *world) pendingWelcomes(p *person) []*roomsv1.PendingWelcome {
	w.t.Helper()
	got, err := w.rooms.GetWelcomes(w.as(p), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	return got.GetWelcomes()
}

func TestReAddingAMemberKeepsItsPresenceAndWrites(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t5")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.mustCommitUnjoined(alice, group, 1, []*person{bob}, nil)

	ok, err := directory.IsMember(t.Context(), group, bob.actor.Account)
	if err != nil || !ok {
		t.Fatalf("member %v, %v: a dummy re-add hid a member", ok, err)
	}
	if _, err := w.send(bob, group, 2, mls.ContentApplication); err != nil {
		t.Fatalf("a re-added member writes: %v", err)
	}
}

func TestRemovedDeviceReturnsOnlyThroughANewInviteWelcomeAndJoinedAck(t *testing.T) {
	t.Parallel()
	var directory rooms.Directory
	w := newWorld(t, fx.Populate(&directory))
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t6")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob})

	if _, err := w.send(bob, group, 2, mls.ContentApplication); err == nil {
		t.Fatal("a removed device writes")
	}
	w.mustCommitUnjoined(alice, group, 2, []*person{bob}, nil)
	if ok, err := directory.IsMember(t.Context(), group, bob.actor.Account); err != nil || ok {
		t.Fatalf("a re-invited device is a member %v, %v, before it joins", ok, err)
	}
	w.ackWelcomes(bob, true)
	if _, err := w.send(bob, group, 3, mls.ContentApplication); err != nil {
		t.Fatalf("the re-joined device writes: %v", err)
	}
}

func TestRemovedAccountReadsTheLogOnlyUpToItsRemoval(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "t7")
	w.mustCommit(alice, group, 0, []*person{bob}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{bob})
	if _, err := w.send(alice, group, 2, mls.ContentApplication); err != nil {
		t.Fatal(err)
	}

	log, err := w.log(bob, group, 0)
	if err != nil || len(log.GetEntries()) != 2 || log.GetHeadSeq() != 2 {
		t.Fatalf("entries %d head %d, %v, want the two commits and head 2", len(log.GetEntries()), log.GetHeadSeq(), err)
	}
}

func TestSameAccountRemovalDropsTheDeviceFromTheGroup(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	alice2 := w.sibling(alice, "alice-second")
	group := w.newGroup(alice, "t8")
	w.mustCommit(alice, group, 0, []*person{alice2}, nil)
	w.mustCommit(alice, group, 1, nil, []*person{alice2})

	_, err := w.send(alice2, group, 2, mls.ContentApplication)
	platformtest.Expect(t, err, connect.CodeNotFound, "group_not_found")
}
