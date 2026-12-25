package catalog_test

import (
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func enforceTiers(c *platform.Config) { c.EnforceTiers = true }

const unlinkedPackLimit = 3

// link makes inviter and joiner share a group through the room use cases.
func (w *world) link(inviter, joiner *person) {
	w.t.Helper()
	rooms := roomsv1connect.NewRoomServiceClient(w.first.app.Client)
	group := make([]byte, 32)
	copy(group, inviter.actor.Account[:16])
	copy(group[16:], joiner.actor.Account[:16])
	if _, err := rooms.CreateGroup(w.as(inviter.token), &roomsv1.CreateGroupRequest{GroupId: group}); err != nil {
		w.t.Fatal(err)
	}
	w.clock.Advance(2 * time.Second)
	to := &roomsv1.DeviceRef{AccountId: joiner.actor.Account, DeviceId: joiner.actor.Device()}
	_, err := rooms.SendCommit(w.as(inviter.token), &roomsv1.SendCommitRequest{
		GroupId: group, Commit: testkit.MLSMessage(group, 0, testkit.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{to}},
		Welcomes: []*roomsv1.WelcomeSend{{To: to, KeyPackageRef: []byte("kp"), Welcome: []byte("welcome")}},
	})
	if err != nil {
		w.t.Fatal(err)
	}
	got, err := rooms.GetWelcomes(w.as(joiner.token), &roomsv1.GetWelcomesRequest{})
	if err != nil {
		w.t.Fatal(err)
	}
	ack := &roomsv1.AckWelcomesRequest{}
	for _, welcome := range got.GetWelcomes() {
		ack.JoinedIds = append(ack.JoinedIds, welcome.GetId())
	}
	if _, err := rooms.AckWelcomes(w.as(joiner.token), ack); err != nil {
		w.t.Fatal(err)
	}
}

// afterLinking polls f, moving the clock past the cache of an unlinked answer before each try.
func (w *world) afterLinking(what string, f func() bool) {
	w.t.Helper()
	platformtest.Eventually(w.t, what, func() bool {
		w.clock.Advance(31 * time.Second)
		return f()
	})
}

func (w *world) expectUnlinked(err error, limit string) {
	w.t.Helper()
	platformtest.Expect(w.t, err, connect.CodePermissionDenied, "account_unlinked")
	if got := platformtest.ErrorInfo(err).GetMetadata()["limit"]; got != limit {
		w.t.Fatalf("limit in the error metadata = %q, want %q", got, limit)
	}
}

func (w *world) refused(limit string) float64 {
	w.t.Helper()
	n, _ := platformtest.Sample(w.t, w.registry, "fresence_tier_refused_total", map[string]string{"limit": limit})
	return n
}

func TestUnlinkedAccountStoresThreePacksThenLinkedOneStoresMore(t *testing.T) {
	t.Parallel()
	w := newWorld(t, enforceTiers)
	alice, bob := w.register("alice"), w.register("bob")
	for _, label := range []string{"a", "b", "c"} {
		if err := w.putPack(alice, packID(label), []byte{1}); err != nil {
			t.Fatalf("pack %s: %v", label, err)
		}
	}

	w.expectUnlinked(w.putPack(alice, packID("d"), []byte{1}), platform.LimitPacks)
	if _, err := w.getPack(packID("d")); connect.CodeOf(err) != connect.CodeNotFound {
		t.Fatalf("the refused pack is stored: %v", err)
	}
	if err := w.putPack(alice, packID("a"), []byte{1}); err != nil {
		t.Fatalf("storing an existing pack again at the limit: %v", err)
	}
	if got := w.refused(platform.LimitPacks); got != 1 {
		t.Fatalf("fresence_tier_refused_total{limit=packs} = %v, want 1", got)
	}

	w.link(alice, bob)
	w.afterLinking("the fourth pack passes once the account is linked", func() bool {
		return w.putPack(alice, packID("d"), []byte{1}) == nil
	})
	if err := w.putPack(alice, packID("e"), []byte{1}); err != nil {
		t.Fatalf("fifth pack of a linked account: %v", err)
	}
}

func TestUnlinkedAccountKeepsTheLinkedLimitsWhenTiersAreNotEnforced(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil)
	alice := w.register("alice")

	for i := range unlinkedPackLimit + 1 {
		if err := w.putPack(alice, packID("free-"+string(rune('a'+i))), []byte{1}); err != nil {
			t.Fatalf("pack %d with the switch off: %v", i+1, err)
		}
	}
}
