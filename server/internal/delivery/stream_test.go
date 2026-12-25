package delivery_test

import (
	"net/http"
	"slices"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connecthttp"
	"github.com/prometheus/client_golang/prometheus"
	"google.golang.org/protobuf/types/known/durationpb"

	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

type replica struct {
	app      *platformtest.TestApp
	registry *prometheus.Registry
	rooms    roomsv1connect.RoomServiceClient
	delivery deliveryv1connect.DeliveryServiceClient
}

func (w *world) secondReplica() *replica {
	w.t.Helper()
	r := &replica{}
	app, err := platformtest.Start(w.t, w.deps, w.options(w.withSender, &r.registry)...)
	if err != nil {
		w.t.Fatal(err)
	}
	r.app = app
	r.rooms = roomsv1connect.NewRoomServiceClient(app.Client)
	r.delivery = deliveryv1connect.NewDeliveryServiceClient(app.Client)
	return r
}

func (f *feed) ended() error {
	f.t.Helper()
	select {
	case <-f.done:
	case <-time.After(15 * time.Second):
		f.t.Fatal("the stream did not end within 15s")
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	return f.err
}

func (f *feed) logItems(group []byte) []uint64 {
	f.mu.Lock()
	defer f.mu.Unlock()
	var seqs []uint64
	for _, m := range f.msgs {
		if item := m.GetGroupLog(); item != nil && string(item.GetGroupId()) == string(group) {
			seqs = append(seqs, item.GetSeq())
		}
	}
	return seqs
}

func TestHeartbeatsKeepComingOnAnIdleStreamAndCarryTheServerTime(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	f := w.subscribe(bob)
	f.waitOpen()
	w.clock.Advance(time.Hour)
	want := w.clock.Now().Add(-time.Second)

	platformtest.Eventually(t, "heartbeats stamped after the clock moved", func() bool {
		f.mu.Lock()
		defer f.mu.Unlock()
		n := 0
		for _, m := range f.msgs {
			if hb := m.GetHeartbeat(); hb != nil && hb.GetServerTime().AsTime().After(want) {
				n++
			}
		}
		return n >= 3
	})
}

func TestEntryThroughAnotherReplicaReachesTheStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.secondReplica()
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "replicas")
	w.add(group, alice, bob)
	f := w.subscribe(bob)
	late := w.subscribe(carol)
	f.waitForLog("bob's open", group, 0)
	late.waitOpen()

	w.clock.Advance(2 * time.Second)
	res, err := second.rooms.SendMessage(w.as(alice), &roomsv1.SendMessageRequest{
		GroupId: group, Epoch: 1, Message: testkit.MLSMessage(group, 1, testkit.ContentApplication),
	})
	if err != nil {
		t.Fatal(err)
	}
	f.waitForLog("the entry sent through the other replica", group, res.GetSeq())

	w.clock.Advance(2 * time.Second)
	ref := &roomsv1.DeviceRef{AccountId: carol.actor.Account, DeviceId: carol.actor.Device()}
	if _, err := second.rooms.SendCommit(w.as(alice), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 1, Commit: testkit.MLSMessage(group, 1, testkit.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{ref}},
		Welcomes: []*roomsv1.WelcomeSend{{To: ref, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}},
	}); err != nil {
		t.Fatal(err)
	}
	ackJoined(w.as(carol), t, second.rooms)
	late.waitForLog("the group a commit through the other replica added carol to", group, 0)
}

func TestReplicasAgreeOnAccountsOnline(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.secondReplica()
	bob := w.register("bob")
	w.subscribeAs(bob, true).waitOpen()

	for name, registry := range map[string]*prometheus.Registry{"first": w.registry, "second": second.registry} {
		platformtest.Eventually(t, name+" replica counts bob online", func() bool {
			n, _ := platformtest.Sample(t, registry, "fresence_accounts_online", nil)
			return n == 1
		})
	}
}

func TestRemovedMemberGetsOneLastItemAndNothingAfter(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "kick")
	w.add(group, alice, bob)
	f := w.subscribe(bob)
	f.waitForLog("bob's open", group, 0)

	w.clock.Advance(2 * time.Second)
	ref := &roomsv1.DeviceRef{AccountId: bob.actor.Account, DeviceId: bob.actor.Device()}
	if _, err := w.rooms.SendCommit(w.as(alice), &roomsv1.SendCommitRequest{
		GroupId: group, Epoch: 1, Commit: testkit.MLSMessage(group, 1, testkit.ContentCommit),
		Meta: &roomsv1.Meta{Removed: []*roomsv1.DeviceRef{ref}},
	}); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the last item that makes bob read the removing commit", func() bool {
		items := f.logItems(group)
		return len(items) >= 2 && items[len(items)-1] == 0
	})
	time.Sleep(settle)
	before := f.logItems(group)

	w.epochs[string(group)] = 2
	w.send(group, alice)
	time.Sleep(settle)
	if got := f.logItems(group); !slices.Equal(got, before) {
		t.Fatalf("bob's stream got group items %v after the removal, had %v", got, before)
	}
}

func TestFourthStreamOfADeviceEndsTheOldest(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	streams := make([]*feed, 4)
	for i := range streams {
		streams[i] = w.subscribe(bob)
		streams[i].waitOpen()
	}
	platformtest.Expect(t, streams[0].ended(), connect.CodeAborted, "stream_replaced")
	select {
	case <-streams[3].done:
		t.Fatal("the newest stream ended")
	default:
	}
}

func TestSubscribeOpensArePerDeviceRateLimited(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	for range 6 {
		w.subscribe(bob).waitOpen()
	}
	refused := w.subscribe(bob)
	err := refused.ended()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "stream_rate_limited")
	if platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"] == "" {
		t.Fatal("a refused open does not say when to come back")
	}
	w.subscribe(alice).waitOpen()

	w.clock.Advance(11 * time.Second)
	w.subscribe(bob).waitOpen()
}

func TestRevokedDeviceStreamEndsAndItsSiblingKeepsHearing(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	tablet := w.sibling(bob)
	group := w.newGroup(alice, "revoke")
	w.add(group, alice, bob)
	phoneFeed, tabletFeed := w.subscribe(bob), w.subscribe(tablet)
	phoneFeed.waitOpen()
	tabletFeed.waitOpen()

	w.revokeDevice(bob, tablet.actor)
	platformtest.Expect(t, tabletFeed.ended(), connect.CodeUnauthenticated, "access_revoked")
	seq := w.send(group, alice)
	phoneFeed.waitForLog("the entry on the device that stayed", group, seq)
}

func TestClosedAccountLosesEveryStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	tablet := w.sibling(bob)
	phoneFeed, tabletFeed := w.subscribe(bob), w.subscribe(tablet)
	phoneFeed.waitOpen()
	tabletFeed.waitOpen()

	w.closeAccount(bob)
	platformtest.Expect(t, phoneFeed.ended(), connect.CodeUnauthenticated, "access_revoked")
	platformtest.Expect(t, tabletFeed.ended(), connect.CodeUnauthenticated, "access_revoked")
}

func TestErasedAccountLosesItsStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	f := w.subscribe(bob)
	f.waitOpen()
	if err := w.eraser.Erase(t.Context(), bob.actor.Account); err != nil {
		t.Fatal(err)
	}
	platformtest.Expect(t, f.ended(), connect.CodeUnauthenticated, "access_revoked")
}

func TestLostBusEndsStreams(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	f := w.subscribe(bob)
	f.waitOpen()
	w.app.Bus.Down()
	platformtest.Expect(t, f.ended(), connect.CodeUnavailable, "bus_lost")
	w.app.Bus.Up()
	platformtest.Eventually(t, "a stream opens again once the bus is back", func() bool {
		w.clock.Advance(11 * time.Second)
		again := w.subscribe(bob)
		platformtest.Eventually(t, "the heartbeat or the end", func() bool {
			again.mu.Lock()
			defer again.mu.Unlock()
			return len(again.msgs) > 0 || again.err != nil
		})
		again.mu.Lock()
		defer again.mu.Unlock()
		return again.err == nil
	})
}

func TestStreamTheClientCancelsIsLoggedAsCanceledNotOk(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	f := w.subscribe(bob)
	f.waitOpen()
	f.cancel()
	platformtest.Eventually(t, "the canceled stream in the log", func() bool {
		for _, line := range w.app.Logs.Lines("rpc_request_handled") {
			if line["procedure"] == deliveryv1connect.DeliveryServiceSubscribeProcedure {
				return line["code"] == "canceled"
			}
		}
		return false
	})
}

func TestGroupLogItemLagIsObservedPerStreamWrite(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "lag")
	w.add(group, alice, bob)
	f := w.subscribe(bob)
	f.waitForLog("bob's open", group, 0)

	seq := w.send(group, alice)
	f.waitForLog("the entry", group, seq)
	platformtest.Eventually(t, "a lag observation for the entry", func() bool {
		n, _, _ := platformtest.Observations(t, w.registry, "fresence_delivery_lag_seconds", map[string]string{"kind": "group_log"})
		return n > 0
	})
}

func (f *feed) joinRequests(group []byte) int {
	f.mu.Lock()
	defer f.mu.Unlock()
	n := 0
	for _, m := range f.msgs {
		if item := m.GetJoinRequest(); item != nil && string(item.GetGroupId()) == string(group) {
			n++
		}
	}
	return n
}

func (w *world) requestJoin(group []byte, author, joiner *person) {
	w.t.Helper()
	invite := make([]byte, 16)
	invite[0] = 1
	_, err := w.rooms.RegisterInvite(w.as(author), &roomsv1.RegisterInviteRequest{
		GroupId: group, InviteId: invite, Lifetime: durationpb.New(time.Hour),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	_, err = w.rooms.RequestJoin(w.as(joiner), &roomsv1.RequestJoinRequest{
		GroupId: group, InviteId: invite, RequestId: make([]byte, 16),
		JoinerAccountId: joiner.actor.Account, JoinerDeviceKey: joiner.actor.Device(), Mac: make([]byte, 32),
	})
	if err != nil {
		w.t.Fatal(err)
	}
}

func TestJoinRequestReachesOnlyTheInviteAuthorsStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "joinreq")
	w.add(group, alice, bob)
	author, member := w.subscribe(alice), w.subscribe(bob)
	author.waitOpen()
	member.waitOpen()

	w.requestJoin(group, alice, carol)

	platformtest.Eventually(t, "the join request item on the invite author's stream", func() bool { return author.joinRequests(group) == 1 })
	time.Sleep(settle)
	if n := member.joinRequests(group); n != 0 {
		t.Fatalf("a member who is not the invite author got %d join request items", n)
	}
	if n := author.joinRequests(group); n != 1 {
		t.Fatalf("the author got %d join request items, want 1", n)
	}
}

func TestARefusedJoinReachesTheJoinersStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol, dave := w.register("alice"), w.register("carol"), w.register("dave")
	group := w.newGroup(alice, "joinno")
	w.requestJoin(group, alice, carol)
	joiner, stranger := w.subscribe(carol), w.subscribe(dave)
	joiner.waitOpen()
	stranger.waitOpen()

	invite := make([]byte, 16)
	invite[0] = 1
	if _, err := w.rooms.RefuseJoin(w.as(alice), &roomsv1.RefuseJoinRequest{GroupId: group, InviteId: invite, RequestId: make([]byte, 16)}); err != nil {
		t.Fatal(err)
	}

	joiner.waitForLog("the refusal notice", group, 0)
	time.Sleep(settle)
	if seqs := stranger.logItems(group); len(seqs) != 0 {
		t.Fatalf("a stranger's stream got %v of the group", seqs)
	}
}

func TestOfflineInviteAuthorFindsTheJoinRequestWhenTheStreamOpens(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol := w.register("alice"), w.register("carol")
	group := w.newGroup(alice, "joinoff")

	w.requestJoin(group, alice, carol)

	f := w.subscribe(alice)
	f.waitForLog("the author's open names the group", group, 0)
	pending, err := w.rooms.ListJoinRequests(w.as(alice), &roomsv1.ListJoinRequestsRequest{})
	if err != nil {
		t.Fatal(err)
	}
	if len(pending.GetRequests()) != 1 {
		t.Fatalf("the author lists %d requests after the stream opens, want 1", len(pending.GetRequests()))
	}
}

func TestStopEndsOpenStreamsAtOnceAsUnavailable(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	protocols := new(http.Protocols)
	protocols.SetUnencryptedHTTP2(true)
	transport := &http.Transport{Protocols: protocols}
	t.Cleanup(transport.CloseIdleConnections)
	client := deliveryv1connect.NewDeliveryServiceClient(connect.NewClient(
		connecthttp.NewTransport(&http.Client{Transport: transport}, w.app.ListenURL, connecthttp.WithGRPC())))
	f := w.subscribeVia(client, bob, false)
	f.waitOpen()

	started := time.Now()
	if err := w.app.Stop(); err != nil {
		t.Errorf("stop: %v", err)
	}
	took := time.Since(started)

	platformtest.Expect(t, f.ended(), connect.CodeUnavailable, "server_stopping")
	t.Logf("stopped in %s", took)
	if took > time.Second {
		t.Errorf("the stop with an idle stream took %s", took)
	}
}
