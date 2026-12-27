package delivery_test

import (
	"bytes"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (f *feed) presenceOf(account []byte) *deliveryv1.Presence {
	f.mu.Lock()
	defer f.mu.Unlock()
	var last *deliveryv1.Presence
	for _, m := range f.msgs {
		if p := m.GetPresence(); p != nil && bytes.Equal(p.GetAccountId(), account) {
			last = p
		}
	}
	return last
}

func (f *feed) presenceCount(account []byte) int {
	f.mu.Lock()
	defer f.mu.Unlock()
	n := 0
	for _, m := range f.msgs {
		if p := m.GetPresence(); p != nil && bytes.Equal(p.GetAccountId(), account) {
			n++
		}
	}
	return n
}

func (f *feed) waitPresence(what string, account []byte, online bool) {
	f.t.Helper()
	platformtest.Eventually(f.t, what, func() bool {
		p := f.presenceOf(account)
		return p != nil && p.GetOnline() == online
	})
}

func (w *world) setPresence(p *person, present bool) {
	w.t.Helper()
	if _, err := w.delivery.SetPresence(w.as(p), &deliveryv1.SetPresenceRequest{Present: present}); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) friends(labels ...string) (*person, *person, []byte) {
	w.t.Helper()
	a, b := w.register(labels[0]), w.register(labels[1])
	group := w.newGroup(a, labels[0]+labels[1])
	w.add(group, a, b)
	return a, b, group
}

func TestPresentStreamMakesTheAccountOnlineForRoomMembers(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	watcher.waitPresence("bob offline at the open", bob.actor.Account, false)

	w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)
}

// To the server a lost network looks like this stream: every write succeeds and no call ever follows it.
func TestAPhoneThatLostTheNetworkDoesNotStayOnlineForItsFriend(t *testing.T) {
	t.Parallel()
	w := startWorld(t, true, silentAfter(testSilence))
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribeAnswering(alice, false, w.delivery)
	lost := w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	watcher.waitPresence("bob offline once his phone went silent", bob.actor.Account, false)
	<-lost.done
	platformtest.Expect(t, lost.err, connect.CodeUnavailable, "stream_silent")
	watcher.stillOpen()
}

func TestAnAnswerThroughAnotherReplicaKeepsTheStream(t *testing.T) {
	t.Parallel()
	w := startWorld(t, true, silentAfter(testSilence))
	var registry *prometheus.Registry
	other, err := platformtest.Start(t, w.deps, append(w.options(false, &registry), silentAfter(testSilence))...)
	if err != nil {
		t.Fatal(err)
	}
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribeAnswering(alice, false, deliveryv1connect.NewDeliveryServiceClient(other.Client))
	lost := w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	<-lost.done
	watcher.stillOpen()
}

func TestAnUnchangedPresenceIsNotToldToMembers(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)
	time.Sleep(settle)
	before := watcher.presenceCount(bob.actor.Account)

	for range 5 {
		w.setPresence(bob, true)
	}
	time.Sleep(settle)
	if got := watcher.presenceCount(bob.actor.Account); got != before {
		t.Fatalf("%d presence items of bob after unchanged presence, had %d", got, before)
	}
}

// testSilence leaves room for an answer that a loaded machine delays.
const testSilence = 2 * time.Second

func silentAfter(d time.Duration) fx.Option {
	return fx.Decorate(func(t *delivery.Tuning) *delivery.Tuning {
		short := *t
		short.Silence = d
		return &short
	})
}

func (f *feed) stillOpen() {
	f.t.Helper()
	select {
	case <-f.done:
		f.t.Fatalf("the answering stream ended: %v", f.err)
	default:
	}
}

func TestAnOnlineAccountIsSeenNow(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	w.subscribeAs(bob, true)
	watcher := w.subscribe(alice)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	seen := watcher.presenceOf(bob.actor.Account).GetLastSeen().AsTime()
	if d := w.clock.Now().Sub(seen).Abs(); d > time.Second {
		t.Fatalf("an online account is seen %v away from now", d)
	}
}

func TestPublishingWithoutAStreamDoesNotChangePresence(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, group := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	watcher.waitPresence("bob offline", bob.actor.Account, false)
	before := watcher.presenceCount(bob.actor.Account)

	seq := w.send(group, bob)
	watcher.waitForLog("bob's message", group, seq)
	time.Sleep(settle)
	if got := watcher.presenceCount(bob.actor.Account); got != before {
		t.Fatalf("%d presence items of bob after his message, had %d", got, before)
	}
	if watcher.presenceOf(bob.actor.Account).GetOnline() {
		t.Fatal("a message made its author online")
	}
}

func TestPresentFalseWithAStreamMakesTheAccountOffline(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	w.setPresence(bob, false)
	watcher.waitPresence("bob offline with his stream open", bob.actor.Account, false)
	w.setPresence(bob, true)
	watcher.waitPresence("bob online again", bob.actor.Account, true)
}

func TestSettingPresenceWithoutAStreamIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := w.register("bob")
	_, err := w.delivery.SetPresence(w.as(bob), &deliveryv1.SetPresenceRequest{Present: true})
	platformtest.Expect(t, err, connect.CodeFailedPrecondition, "no_stream")
}

func TestSettingPresenceDoesNotWaitOutAHungBus(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)
	w.setPresence(bob, false)

	w.app.Bus.Hang()
	started := time.Now()
	_, err := w.delivery.SetPresence(w.as(bob), &deliveryv1.SetPresenceRequest{Present: true})
	took := time.Since(started)
	w.app.Bus.Up()
	platformtest.Expect(t, err, connect.CodeUnavailable, "bus_lost")
	if took > 10*time.Second {
		t.Fatalf("the answer took %s", took)
	}
}

func TestClosingAnAccountDeletesItsLastSeen(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	_, bob, _ := w.friends("alice", "bob")
	pool, err := pgxpool.New(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	rows := func() int {
		var n int
		if err := pool.QueryRow(t.Context(), "SELECT count(*) FROM delivery.last_seen WHERE account_id = $1", bob.actor.Account).Scan(&n); err != nil {
			t.Fatal(err)
		}
		return n
	}
	stream := w.subscribeAs(bob, true)
	stream.waitOpen()
	stream.cancel()
	platformtest.Eventually(t, "bob's last seen is kept when his stream ends", func() bool { return rows() == 1 })

	w.closeAccount(bob)

	platformtest.Eventually(t, "the closed account's last seen is deleted", func() bool { return rows() == 0 })
}

func TestHiddenStreamFreezesLastSeen(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	w.subscribeAs(bob, true)
	watcher := w.subscribe(alice)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	w.setPresence(bob, false)
	frozen := w.clock.Now()
	watcher.waitPresence("bob offline", bob.actor.Account, false)
	w.clock.Advance(3 * time.Hour)
	time.Sleep(2 * settle)

	late := w.subscribe(alice)
	late.waitPresence("bob offline for a new stream", bob.actor.Account, false)
	seen := late.presenceOf(bob.actor.Account).GetLastSeen().AsTime()
	if d := frozen.Sub(seen).Abs(); d > time.Second {
		t.Fatalf("last seen moved %v from the moment bob went hidden while his stream stayed open", d)
	}
}

func TestHiddenStreamLeavesThePresenceVersionAlone(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	watcher.waitPresence("bob offline", bob.actor.Account, false)
	before := watcher.presenceCount(bob.actor.Account)
	version := watcher.presenceOf(bob.actor.Account).GetVersion()

	w.subscribeAs(bob, false).waitOpen()
	time.Sleep(settle)
	if watcher.presenceCount(bob.actor.Account) != before || watcher.presenceOf(bob.actor.Account).GetVersion() != version {
		t.Fatal("a hidden stream changed what members hear about the account")
	}
}

func TestMembersSeeTheOnlineStateOfAnAccountThatJoins(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, _, group := w.friends("alice", "bob")
	carol := w.register("carol")
	joiner := w.subscribeAs(carol, true)
	watcher := w.subscribeAs(alice, true)
	watcher.waitOpen()
	joiner.waitOpen()

	w.add(group, alice, carol)
	watcher.waitPresence("carol online for a member that was there before", carol.actor.Account, true)
	joiner.waitPresence("alice for the joiner", alice.actor.Account, true)
}

func TestNoPresenceWithoutASharedRoom(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, _, _ := w.friends("alice", "bob")
	stranger := w.register("stranger")
	w.subscribeAs(stranger, true).waitOpen()
	watcher := w.subscribe(alice)
	watcher.waitOpen()
	time.Sleep(settle)
	if watcher.presenceOf(stranger.actor.Account) != nil {
		t.Fatal("presence of an account in no shared group reached the stream")
	}
}

func TestPresencePushedLastIsTheNewestState(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	for range 15 {
		w.setPresence(bob, false)
		w.setPresence(bob, true)
	}
	w.setPresence(bob, false)
	watcher.waitPresence("the newest state, offline", bob.actor.Account, false)
	time.Sleep(settle)
	if p := watcher.presenceOf(bob.actor.Account); p.GetOnline() {
		t.Fatalf("the last presence item is online, the newest state is offline: %v", p)
	}
}

func TestEndingOneStreamOfADeviceKeepsItOnline(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	first, second := w.subscribeAs(bob, true), w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)
	second.waitOpen()

	first.cancel()
	<-first.done
	time.Sleep(settle)
	if !watcher.presenceOf(bob.actor.Account).GetOnline() {
		t.Fatal("bob went offline while one of his streams was alive")
	}
	second.cancel()
	watcher.waitPresence("bob offline after the last stream", bob.actor.Account, false)
}

func TestReconnectsKeepTheDeviceLive(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	old := w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)

	for range 4 {
		old.cancel()
		old = w.subscribeAs(bob, true)
	}
	old.waitOpen()
	time.Sleep(2 * settle)
	if !watcher.presenceOf(bob.actor.Account).GetOnline() {
		t.Fatal("a reconnect during the removal of the old stream left the device offline")
	}
}

func TestStreamThatFailedToStartLeavesPresenceAlone(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, _ := w.friends("alice", "bob")
	watcher := w.subscribe(alice)
	live := w.subscribeAs(bob, true)
	watcher.waitPresence("bob online", bob.actor.Account, true)
	live.waitOpen()

	for range 5 {
		w.subscribeAs(bob, true).waitOpen()
	}
	refused := w.subscribeAs(bob, false)
	<-refused.done
	refused.mu.Lock()
	err := refused.err
	refused.mu.Unlock()
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "stream_rate_limited")
	time.Sleep(settle)
	if !watcher.presenceOf(bob.actor.Account).GetOnline() {
		t.Fatal("a refused stream changed the presence of its device")
	}
}
