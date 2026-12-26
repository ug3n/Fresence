package delivery_test

import (
	"context"
	"errors"
	"slices"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/chain"
	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/fcm"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

var errProviderDown = errors.New("fcm: HTTP 500")

const settle = 400 * time.Millisecond

func (w *world) pushTotal(result string) float64 {
	w.t.Helper()
	n, _ := platformtest.Sample(w.t, w.registry, "fresence_push_total", map[string]string{"result": result})
	return n
}

func (w *world) pushDecisions() float64 {
	var n float64
	for _, r := range []string{"sent", "gone", "failed", "capped", "skipped", "streaming"} {
		n += w.pushTotal(r)
	}
	return n
}

func (w *world) sendAndWaitForDecisions(group []byte, from *person, decisions float64) {
	w.t.Helper()
	before := w.pushDecisions()
	w.send(group, from)
	platformtest.Eventually(w.t, "the wake of the entry decided for every device with a target", func() bool {
		return w.pushDecisions() >= before+decisions
	})
}

func (w *world) signInActor(actor testkit.Actor) string {
	w.t.Helper()
	nonce, err := w.sessions.Challenge(w.t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: actor.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: actor.Account,
	})
	if err != nil {
		w.t.Fatal(err)
	}
	res, err := w.sessions.SignIn(w.t.Context(), &identityv1.SignInRequest{
		DeviceId: actor.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, actor.Key, proof),
	})
	if err != nil {
		w.t.Fatal(err)
	}
	return res.GetToken()
}

func (w *world) appendLink(p *person, link chain.SignedLink) {
	w.t.Helper()
	signed := testkit.LinkToProto(link)
	if _, err := w.accounts.AppendLink(w.as(p), &identityv1.AppendLinkRequest{AccountId: p.actor.Account, SignedLink: signed}); err != nil {
		w.t.Fatal(err)
	}
	p.head++
	p.links = append(p.links, link.Link)
}

func (w *world) sibling(p *person) *person {
	w.t.Helper()
	actor := p.actor.Sibling(w.t, "sibling-"+string(rune('a'+len(p.links))))
	link := p.actor.AddDeviceLink(w.t, actor, p.head+1, p.links[len(p.links)-1])
	w.appendLink(p, link)
	return &person{actor: actor, token: w.signInActor(actor)}
}

func (w *world) revokeDevice(p *person, other testkit.Actor) {
	w.t.Helper()
	link := p.actor.RevokeLink(w.t, other, p.head+1, p.links[len(p.links)-1])
	w.appendLink(p, link)
}

func (w *world) closeAccount(p *person) {
	w.t.Helper()
	link := p.actor.CloseLink(w.t, p.head+1, p.links[len(p.links)-1])
	w.appendLink(p, link)
}

func (w *world) wantPushed(want ...string) {
	w.t.Helper()
	slices.Sort(want)
	got := w.sender.pushed()
	slices.Sort(got)
	if !slices.Equal(got, want) {
		w.t.Fatalf("pushed %v, want %v", got, want)
	}
}

func TestNewPushTargetReplacesTheOldOne(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "replace")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "old")
	w.setTarget(bob, "new")

	w.sendAndWaitForDecisions(group, alice, 1)
	w.wantPushed("new")
}

func TestTokenMovesToTheDeviceThatRegistersItLast(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	tablet := w.sibling(bob)
	group := w.newGroup(alice, "moves")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "shared")
	w.setTarget(tablet, "shared")

	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("shared")
}

func TestRevokedDeviceClosedAndErasedAccountsLoseTheirTargets(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol, dave := w.register("alice"), w.register("bob"), w.register("carol"), w.register("dave")
	tablet := w.sibling(bob)
	group := w.newGroup(alice, "lose")
	for _, p := range []*person{bob, carol, dave} {
		w.add(group, alice, p)
	}
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")
	w.setTarget(tablet, "bob-tablet")
	w.setTarget(carol, "carol-phone")
	w.setTarget(dave, "dave-phone")

	w.revokeDevice(bob, tablet.actor)
	w.closeAccount(carol)
	if err := w.eraser.Erase(t.Context(), dave.actor.Account); err != nil {
		t.Fatal(err)
	}

	platformtest.Eventually(t, "an entry wakes only the device that kept its target", func() bool {
		w.clock.Advance(31 * time.Second)
		before := len(w.sender.pushed())
		w.send(group, alice)
		time.Sleep(settle)
		return slices.Equal(w.sender.pushed()[before:], []string{"bob-phone"})
	})
}

func TestEntryWakesTheDevicesOfTheGroupMembersOnly(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "members")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")
	w.setTarget(carol, "carol-phone")

	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("bob-phone")
}

func TestAJoinRequestWakesTheInvitingDeviceThatHasNoStream(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol := w.register("alice"), w.register("carol")
	tablet := w.sibling(alice)
	group := w.newGroup(alice, "join-wake")
	w.setTarget(alice, "alice-phone")
	w.setTarget(tablet, "alice-tablet")

	w.requestJoin(group, alice, carol)
	platformtest.Eventually(t, "the wake of the join request", func() bool { return len(w.sender.pushed()) > 0 })
	time.Sleep(settle)
	w.wantPushed("alice-phone")
}

func TestAJoinRequestDoesNotPushTheInvitingDeviceThatStreams(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, carol := w.register("alice"), w.register("carol")
	group := w.newGroup(alice, "join-stream")
	f := w.subscribe(alice)
	f.waitOpen()
	w.setTarget(alice, "alice-phone")

	w.requestJoin(group, alice, carol)
	platformtest.Eventually(t, "the wake of the join request decided", func() bool { return w.pushTotal("streaming") == 1 })
	w.wantPushed()
}

func TestEntryDoesNotWakeTheDeviceThatSentIt(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	tablet := w.sibling(alice)
	group := w.newGroup(alice, "sender")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(alice, "alice-phone")
	w.setTarget(tablet, "alice-tablet")
	w.setTarget(bob, "bob-phone")

	w.sendAndWaitForDecisions(group, alice, 2)
	time.Sleep(settle)
	w.wantPushed("alice-tablet", "bob-phone")
}

func TestASlowPushDoesNotDelayTheLogRelay(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "slow-push")
	w.add(group, alice, bob)
	w.add(group, alice, carol)
	f := w.subscribe(carol)
	f.waitForLog("carol's open", group, 0)
	time.Sleep(settle)
	w.setTarget(bob, "slow-token")
	release := make(chan struct{})
	t.Cleanup(func() { close(release) })
	w.sender.answer("slow-token", pushAnswer{hang: release})

	w.send(group, alice)
	platformtest.Eventually(t, "bob's push in flight", func() bool { return len(w.sender.pushed()) == 1 })
	seq := w.send(group, alice)
	f.waitForLog("the next entry on carol's stream while the push hangs", group, seq)
}

func TestAHungPushDoesNotBlockTheDeviceFromChangingItsTarget(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "hung-target")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "hung-token")
	release := make(chan struct{})
	t.Cleanup(func() { close(release) })
	w.sender.answer("hung-token", pushAnswer{hang: release})

	w.send(group, alice)
	platformtest.Eventually(t, "bob's push in flight", func() bool { return len(w.sender.pushed()) == 1 })
	ctx, cancel := context.WithTimeout(w.as(bob), 3*time.Second)
	defer cancel()
	if _, err := w.delivery.SetPushTarget(ctx, &deliveryv1.SetPushTargetRequest{
		Provider: deliveryv1.PushProvider_PUSH_PROVIDER_FCM, Token: "new-token",
	}); err != nil {
		t.Fatalf("a new target while the old one is being pushed: %v", err)
	}
}

func TestAHungPushDoesNotHoldBackTheOtherDevices(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "hung-others")
	w.add(group, alice, bob)
	w.add(group, alice, carol)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")
	w.setTarget(carol, "carol-phone")
	release := make(chan struct{})
	t.Cleanup(func() { close(release) })
	w.sender.answer("bob-phone", pushAnswer{hang: release})
	w.sender.answer("carol-phone", pushAnswer{hang: release})

	w.send(group, alice)
	platformtest.Eventually(t, "both pushes in flight", func() bool { return len(w.sender.pushed()) == 2 })
}

func TestAHungPushServiceDoesNotHoldTheWakesOfLaterEntries(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	var groups [][]byte
	var peers []*person
	for _, name := range []string{"bob", "carol", "dave"} {
		p := w.register(name)
		group := w.newGroup(alice, "outage-"+name)
		w.add(group, alice, p)
		groups, peers = append(groups, group), append(peers, p)
	}
	time.Sleep(settle)
	release := make(chan struct{})
	t.Cleanup(func() { close(release) })
	for i, token := range []string{"bob-phone", "carol-phone", "dave-phone"} {
		w.setTarget(peers[i], token)
		w.sender.answer(token, pushAnswer{hang: release})
	}

	start := time.Now()
	for _, group := range groups {
		w.send(group, alice)
	}
	platformtest.Eventually(t, "every wake decided after one timeout", func() bool { return w.pushDecisions() >= 3 })
	t.Logf("3 wakes decided in %s", time.Since(start))
	w.wantPushed("bob-phone")

	w.clock.Advance(31 * time.Second)
	w.sender.answer("carol-phone", pushAnswer{})
	w.sendAndWaitForDecisions(groups[1], alice, 1)
	w.wantPushed("bob-phone", "carol-phone")
}

func TestFloodOfEntriesReachesADeviceAtMostThirtyTimesAnHour(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "flood")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")

	for range 90 {
		w.clock.Advance(29 * time.Second)
		w.sendAndWaitForDecisions(group, alice, 1)
	}
	if got := len(w.sender.pushed()); got != 30 {
		t.Fatalf("%d pushes in under an hour, want 30", got)
	}
	if w.pushTotal("capped") != 60 {
		t.Fatalf("capped %v, want 60", w.pushTotal("capped"))
	}

	w.clock.Advance(time.Hour)
	w.sendAndWaitForDecisions(group, alice, 1)
	if got := len(w.sender.pushed()); got != 31 {
		t.Fatalf("%d pushes after the window passed, want 31", got)
	}
}

func TestBurstOfEntriesPushesEachDeviceOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "burst")
	w.add(group, alice, bob)
	w.add(group, alice, carol)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")

	for _, sender := range []*person{alice, carol, alice} {
		w.sendAndWaitForDecisions(group, sender, 1)
	}
	w.wantPushed("bob-phone")
}

func TestGoneTokenIsDeletedAndAProviderErrorKeepsTheTarget(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	group := w.newGroup(alice, "provider")
	w.add(group, alice, bob)
	w.add(group, alice, carol)
	time.Sleep(settle)
	w.setTarget(bob, "gone-token")
	w.setTarget(carol, "down-token")
	w.sender.answer("gone-token", pushAnswer{gone: true, err: fcm.ErrRejected})
	w.sender.answer("down-token", pushAnswer{err: errProviderDown})

	w.sendAndWaitForDecisions(group, alice, 2)
	w.wantPushed("down-token", "gone-token")
	if w.pushTotal("gone") != 1 || w.pushTotal("failed") != 1 {
		t.Fatalf("gone %v, failed %v, want 1 each", w.pushTotal("gone"), w.pushTotal("failed"))
	}
	if n := len(w.app.Logs.Lines("push_send_failed")); n != 1 {
		t.Fatalf("%d push_send_failed lines, want 1", n)
	}

	w.clock.Advance(time.Minute)
	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("down-token", "down-token", "gone-token")
}

func (w *world) clearTarget(p *person) {
	w.t.Helper()
	if _, err := w.delivery.ClearPushTarget(w.as(p), &deliveryv1.ClearPushTargetRequest{}); err != nil {
		w.t.Fatal(err)
	}
}

func TestClearingAndSettingATargetDoesNotResetThePushCap(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "reset")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")

	for range 40 {
		w.clock.Advance(29 * time.Second)
		w.sendAndWaitForDecisions(group, alice, 1)
		w.clearTarget(bob)
		w.setTarget(bob, "bob-phone")
		w.sendAndWaitForDecisions(group, alice, 1)
	}
	if got := len(w.sender.pushed()); got != 30 {
		t.Fatalf("%d pushes in under an hour, want 30", got)
	}
}

func TestAClearedDeviceGetsNoPushAndPushesAgainOnceTheWindowAllows(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "back")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "first")
	w.sendAndWaitForDecisions(group, alice, 1)

	w.clearTarget(bob)
	w.clock.Advance(time.Minute)
	decided := w.pushDecisions()
	w.send(group, alice)
	time.Sleep(settle)
	w.wantPushed("first")
	if got := w.pushDecisions(); got != decided {
		t.Fatalf("%v wakes decided for a cleared device", got-decided)
	}

	w.setTarget(bob, "second")
	w.sendAndWaitForDecisions(group, alice, 1)
	w.clearTarget(bob)
	w.setTarget(bob, "third")
	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("first", "second")

	w.clock.Advance(31 * time.Second)
	w.sendAndWaitForDecisions(group, alice, 1)
	time.Sleep(settle)
	w.wantPushed("first", "second", "third")
}

func TestTradingATokenBetweenDevicesDoesNotResetThePushCap(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	tablet := w.sibling(bob)
	group := w.newGroup(alice, "trade")
	w.add(group, alice, bob)
	w.add(group, alice, tablet)
	time.Sleep(settle)

	for _, holder := range []*person{bob, tablet, bob, tablet} {
		w.setTarget(holder, "shared")
		w.sendAndWaitForDecisions(group, alice, 1)
	}
	time.Sleep(settle)
	w.wantPushed("shared", "shared")
}

func TestAGoneTokenDoesNotResetThePushCap(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "garbage")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.sender.answer("garbage", pushAnswer{gone: true, err: fcm.ErrRejected})

	for range 3 {
		w.setTarget(bob, "garbage")
		w.sendAndWaitForDecisions(group, alice, 1)
		time.Sleep(settle)
	}
	w.wantPushed("garbage")
}

func TestADeviceThatKeepsChangingItsPushTargetIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	for range 5 {
		w.setTarget(bob, "bob-phone")
		w.clearTarget(bob)
	}

	_, err := w.delivery.SetPushTarget(w.as(bob), &deliveryv1.SetPushTargetRequest{
		Provider: deliveryv1.PushProvider_PUSH_PROVIDER_FCM, Token: "bob-phone",
	})
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	_, err = w.delivery.ClearPushTarget(w.as(bob), &deliveryv1.ClearPushTargetRequest{})
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")

	w.clock.Advance(10 * time.Second)
	w.setTarget(bob, "bob-phone")
}

func TestServerWithoutCredentialsAcceptsTargetsAndSendsNothing(t *testing.T) {
	t.Parallel()
	w := startWorld(t, false)
	alice, bob := w.register("alice"), w.register("bob")
	group := w.newGroup(alice, "nocreds")
	w.add(group, alice, bob)
	time.Sleep(settle)
	w.setTarget(bob, "bob-phone")

	w.sendAndWaitForDecisions(group, alice, 1)
	if w.pushTotal("skipped") != 1 || w.pushTotal("sent") != 0 || w.pushTotal("failed") != 0 {
		t.Fatalf("skipped %v, sent %v, failed %v", w.pushTotal("skipped"), w.pushTotal("sent"), w.pushTotal("failed"))
	}
	if n := len(w.app.Logs.Lines("push_send_failed")); n != 0 {
		t.Fatalf("%d push_send_failed lines without credentials", n)
	}
}
