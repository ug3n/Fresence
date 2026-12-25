package identity_test

import (
	"bytes"
	"math"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"google.golang.org/protobuf/encoding/protowire"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/identity/internal/domain"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestFirstInstallCreatesAccountThatCanSignIn(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	owner, c := testkit.NewDevice("owner"), testkit.NewChain(t)
	id := w.create(c, owner)
	if !bytes.Equal(id, chain.AccountID(c.Links[0])) {
		t.Fatal("account id is not the SHA-256 of the genesis link")
	}
	token := w.token(owner, id)
	_, err := w.probe(token)
	if err != nil {
		t.Fatalf("authenticated call: %v", err)
	}
}

func TestGenesisSignedByAnotherKeyIsRejected(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	owner, thief := testkit.NewDevice("owner"), testkit.NewDevice("thief")
	forged := testkit.NewChain(t).Sign(thief, testkit.Genesis(owner))
	_, err := w.accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(forged)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, string(chain.RuleGenesisSigner))
	_, err = w.chainOf(chain.AccountID(forged))
	platformtest.Expect(t, err, connect.CodeNotFound, "account_not_found")
}

func TestTwoDevicesAppendOnTheSameHead(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b, c1, c2 := testkit.NewDevice("a"), testkit.NewDevice("b"), testkit.NewDevice("c1"), testkit.NewDevice("c2")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	links := []chain.SignedLink{c.Sign(a, testkit.AddDevice(c1)), c.Sign(b, testkit.AddDevice(c2))}
	errs := make([]error, len(links))
	var wg sync.WaitGroup
	for i := range links {
		wg.Go(func() {
			_, errs[i] = w.accounts.AppendLink(t.Context(), &identityv1.AppendLinkRequest{AccountId: id, SignedLink: testkit.ToProto(links[i])})
		})
	}
	wg.Wait()
	lost := 0
	for i, err := range errs {
		if err == nil {
			c.Record(links[i])
			continue
		}
		platformtest.Expect(t, err, connect.CodeAborted, "chain_head_moved")
		lost = i
	}
	if len(c.Links) != 3 {
		t.Fatalf("got %d links, want exactly one of the two appended", len(c.Links)-2)
	}
	loser := []testkit.Device{c1, c2}[lost]
	signer := []testkit.Device{a, b}[lost]
	w.mustAppend(c, signer, testkit.AddDevice(loser))
	stored, err := w.chainOf(id)
	if err != nil || len(stored) != 4 {
		t.Fatalf("stored chain %d links, err %v, want 4", len(stored), err)
	}
}

func TestLinkOnAnOldHeadLeavesChainUnchanged(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b, late := testkit.NewDevice("a"), testkit.NewDevice("b"), testkit.NewDevice("late")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	stale := c.Sign(a, testkit.AddDevice(late))
	w.mustAppend(c, a, testkit.AddDevice(b))
	platformtest.Expect(t, w.send(c, stale), connect.CodeAborted, "chain_head_moved")
	if stored, _ := w.chainOf(id); len(stored) != 2 {
		t.Fatalf("stored chain has %d links, want 2", len(stored))
	}
}

func TestLiveDeviceAddsScannedDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	if _, err := w.signIn(b, id); connect.CodeOf(err) != connect.CodeUnauthenticated {
		t.Fatalf("device before it is added: got %v, want unauthenticated", err)
	}
	w.mustAppend(c, a, testkit.AddDevice(b))
	w.token(b, id)
}

func TestRevokedDeviceCannotSignLinksAndLosesSessions(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	token := w.token(b, id)
	if _, err := w.probe(token); err != nil {
		t.Fatal(err)
	}
	w.mustAppend(c, a, testkit.Revoke(b))
	_, err := w.probe(token)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	_, err = w.signIn(b, id)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	platformtest.Expect(t, w.tryAppend(c, b, testkit.AddDevice(testkit.NewDevice("friend"))), connect.CodePermissionDenied, string(chain.RuleSignerInactive))
}

func TestDeviceCanRevokeItself(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	w.mustAppend(c, b, testkit.Revoke(b))
	if _, err := w.signIn(b, id); err == nil {
		t.Fatal("a device that revoked itself signed in")
	}
	w.token(a, id)
}

func TestAddDeviceWithoutCoSignatureOfTheAddedKeyIsRefused(t *testing.T) {
	t.Parallel()
	a, joiner, other := testkit.NewDevice("a"), testkit.NewDevice("joiner"), testkit.NewDevice("other")
	for name, coSig := range map[string]func(*testkit.Chain) []byte{
		"missing":      func(*testkit.Chain) []byte { return nil },
		"another key":  func(c *testkit.Chain) []byte { return chain.CoSign(c.AccountID(), other.Key) },
		"signer's own": func(c *testkit.Chain) []byte { return chain.CoSign(c.AccountID(), a.Key) },
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w := newWorld(t)
			c := testkit.NewChain(t)
			id := w.create(c, a)
			platformtest.Expect(t, w.tryAppend(c, a, testkit.AddDeviceCoSig(joiner, coSig)), connect.CodeInvalidArgument, string(chain.RuleCoSig))
			if _, err := w.signIn(joiner, id); err == nil {
				t.Fatal("a device whose add was refused signed in")
			}
		})
	}
}

func TestNothingAppendsAfterClose(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.Close())
	platformtest.Expect(t, w.tryAppend(c, a, testkit.AddDevice(testkit.NewDevice("late"))), connect.CodeFailedPrecondition, "account_closed")
	if stored, err := w.chainOf(id); err != nil || len(stored) != 2 {
		t.Fatalf("a closed account keeps its chain: %d links, %v", len(stored), err)
	}
}

func TestLastActiveDeviceCannotBeRevokedButCloses(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	w.mustAppend(c, a, testkit.Revoke(b))
	platformtest.Expect(t, w.tryAppend(c, a, testkit.Revoke(a)), connect.CodeFailedPrecondition, "last_device")
	w.token(a, id)
	w.mustAppend(c, a, testkit.Close())
}

func TestOversizedLinkIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	w.create(c, a)
	feature := string(bytes.Repeat([]byte("x"), domain.MaxLinkBytes))
	err := w.tryAppend(c, a, testkit.RequiringFeature(feature, testkit.AddDevice(testkit.NewDevice("b"))))
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "link_too_large")
	huge := testkit.NewDevice("huge")
	genesis := testkit.NewChain(t).Sign(huge, testkit.RequiringFeature(feature, testkit.Genesis(huge)))
	_, err = w.accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(genesis)})
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "link_too_large")
}

func TestReadingAChainAfterASeqBeyondInt64ReturnsNothing(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(testkit.NewDevice("b")))
	for _, after := range []uint64{1 << 63, math.MaxUint64} {
		res, err := w.accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: id, AfterSeq: &after})
		if err != nil || len(res.GetLinks()) != 0 {
			t.Fatalf("after_seq %d: %d links, %v, want none", after, len(res.GetLinks()), err)
		}
	}
}

func TestUnknownRequiredFeatureIsRejectedNamingIt(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	w.create(c, a)
	err := w.tryAppend(c, a, testkit.RequiringFeature("telepathy", testkit.AddDevice(testkit.NewDevice("b"))))
	platformtest.Expect(t, err, connect.CodeInvalidArgument, string(chain.RuleUnknownFeature))
	if platformtest.ErrorInfo(err).GetMetadata()["feature"] != "telepathy" {
		t.Fatalf("error %v does not name the feature", err)
	}
}

func TestEleventhDeviceIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	w.create(c, a)
	for i := 1; i < 10; i++ {
		w.mustAppend(c, a, testkit.AddDevice(testkit.NewDevice("d"+strconv.Itoa(i))))
	}
	platformtest.Expect(t, w.tryAppend(c, a, testkit.AddDevice(testkit.NewDevice("eleventh"))), connect.CodeResourceExhausted, "device_quota")
}

func TestAppendLinkIsRateLimitedPerNetwork(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	a, stranger := testkit.NewDevice("a"), testkit.NewDevice("stranger")
	c := testkit.NewChain(t)
	w.create(c, a)
	for range 60 {
		platformtest.Expect(t, w.send(c, c.Sign(stranger, testkit.AddDevice(stranger))), connect.CodePermissionDenied, "signer_inactive")
	}
	err := w.send(c, c.Sign(stranger, testkit.AddDevice(stranger)))
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "chain_append_rate_limited")
	w.clock.Advance(time.Second)
	w.mustAppend(c, a, testkit.AddDevice(testkit.NewDevice("b")))
}

func TestGetChainIsRateLimitedPerNetworkAndSite(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, limited(t, true), clock)
	a := testkit.NewDevice("a")
	id := w.create(testkit.NewChain(t), a)
	read := func(addr string) (int, string) {
		return w.postOverHTTP("AccountService/GetChain", &identityv1.GetChainRequest{AccountId: id}, addr)
	}
	for i := range 500 {
		if status, body := read("2001:db8:9:1::1"); status != http.StatusOK {
			t.Fatalf("read %d: %d %s", i, status, body)
		}
	}
	status, body := read("2001:db8:9:1::2")
	if status != http.StatusTooManyRequests || !strings.Contains(body, "chain_read_rate_limited") {
		t.Fatalf("501st read from one /64: %d %s, want chain_read_rate_limited", status, body)
	}
	if status, body := read("203.0.113.5"); status != http.StatusOK {
		t.Fatalf("another network: %d %s", status, body)
	}
	clock.Advance(time.Second)
	if status, body := read("2001:db8:9:1::3"); status != http.StatusOK {
		t.Fatalf("a read after the refill: %d %s", status, body)
	}

	for i := range 2000 {
		if status, body := read("2001:db8:a:" + strconv.FormatInt(int64(i+1), 16) + "::1"); status != http.StatusOK {
			t.Fatalf("site read %d: %d %s", i, status, body)
		}
	}
	status, body = read("2001:db8:a:ffff::1")
	if status != http.StatusTooManyRequests || !strings.Contains(body, "chain_read_rate_limited") {
		t.Fatalf("read past the site limit from a fresh /64: %d %s, want chain_read_rate_limited", status, body)
	}
}

func TestErasedAccountCannotBeCreatedAgain(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	log := &eventLog{}
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser), eventsModule(log))
	a := testkit.NewDevice("a")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	token := w.token(a, id)

	if err := eraser.Erase(t.Context(), id); err != nil {
		t.Fatal(err)
	}
	log.waitFor(t, events.SubjectAccountGone, 1)
	genesis := &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(c.Links[0])}
	_, err := w.accounts.CreateAccount(t.Context(), genesis)
	platformtest.Expect(t, err, connect.CodeFailedPrecondition, "account_erased")
	platformtest.Expect(t, w.tryAppend(c, a, testkit.AddDevice(testkit.NewDevice("b"))), connect.CodeNotFound, "account_not_found")
	if _, err := w.signIn(a, id); err == nil {
		t.Fatal("a device of an erased account signed in")
	}
	_, err = w.probe(token)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestDeviceDirectoryFollowsTheChain(t *testing.T) {
	t.Parallel()
	var directory identity.DeviceDirectory
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&directory, &eraser))
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	id := w.create(c, a)
	check := func(device testkit.Device, wantSeq uint64, want bool) {
		t.Helper()
		seq, active, err := directory.DeviceActive(t.Context(), id, device.ID())
		if err != nil || seq != wantSeq || active != want {
			t.Fatalf("device %x: seq %d active %v err %v, want seq %d active %v", device.ID()[:4], seq, active, err, wantSeq, want)
		}
		if active, err := directory.DeviceActiveUnlocked(t.Context(), id, device.ID()); err != nil || active != want {
			t.Fatalf("device %x without the lock: active %v err %v, want %v", device.ID()[:4], active, err, want)
		}
	}
	check(a, 0, true)
	check(b, 0, false)
	w.mustAppend(c, a, testkit.AddDevice(b))
	check(b, 1, true)
	w.mustAppend(c, b, testkit.Revoke(a))
	check(a, 2, false)
	check(b, 2, true)

	other := testkit.NewDevice("stranger")
	if seq, active, err := directory.DeviceActive(t.Context(), []byte("unknown account"), other.ID()); err != nil || active || seq != 0 {
		t.Fatalf("unknown account: seq %d active %v err %v", seq, active, err)
	}
	w.mustAppend(c, b, testkit.Close())
	check(b, 3, false)

	if err := eraser.Erase(t.Context(), id); err != nil {
		t.Fatal(err)
	}
	if seq, active, err := directory.DeviceActive(t.Context(), id, b.ID()); err != nil || active || seq != 0 {
		t.Fatalf("erased account: seq %d active %v err %v", seq, active, err)
	}
}

func TestChainEventsReachSubscribers(t *testing.T) {
	t.Parallel()
	log := &eventLog{}
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, eventsModule(log))
	a, b := testkit.NewDevice("a"), testkit.NewDevice("b")
	c := testkit.NewChain(t)
	w.create(c, a)
	w.mustAppend(c, a, testkit.AddDevice(b))
	w.mustAppend(c, a, testkit.Revoke(b))
	w.mustAppend(c, a, testkit.Close())
	log.waitFor(t, events.SubjectChainAppended, 4)
	if got := log.count(events.SubjectAccountCreated); got != 1 {
		t.Fatalf("account_created events after four appends: %d, want 1", got)
	}
	log.waitFor(t, events.SubjectDeviceRevoked, 1)
	log.waitFor(t, events.SubjectAccountGone, 1)
}

func TestDeviceKeyOfAnotherAccountCannotBeAdded(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob, mallory, spare := testkit.NewDevice("bob"), testkit.NewDevice("mallory"), testkit.NewDevice("spare")
	bobChain, malloryChain := testkit.NewChain(t), testkit.NewChain(t)
	w.create(bobChain, bob)
	malloryID := w.create(malloryChain, mallory)

	platformtest.Expect(t, w.tryAppend(malloryChain, mallory, testkit.AddDevice(bob)), connect.CodeInvalidArgument, "device_taken")
	if stored, err := w.chainOf(malloryID); err != nil || len(stored) != 1 {
		t.Fatalf("a refused add_device must leave the chain alone: %d links, %v", len(stored), err)
	}

	w.mustAppend(bobChain, bob, testkit.AddDevice(spare))
	w.mustAppend(bobChain, bob, testkit.Revoke(spare))
	platformtest.Expect(t, w.tryAppend(malloryChain, mallory, testkit.AddDevice(spare)), connect.CodeInvalidArgument, "device_taken")
	if _, err := w.signIn(bob, malloryID); err == nil {
		t.Fatal("bob signed in to mallory's account")
	}
}

func TestGenesisWithADeviceKeyOfAnotherAccountIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	bob := testkit.NewDevice("bob")
	w.create(testkit.NewChain(t), bob)
	withExtraField := func(c *testkit.Chain, l *identityv1.Link) {
		testkit.Genesis(bob)(c, l)
		l.GetGenesis().ProtoReflect().SetUnknown(protowire.AppendVarint(protowire.AppendTag(nil, 99, protowire.VarintType), 1))
	}
	forged := testkit.NewChain(t).Sign(bob, withExtraField)
	_, err := w.accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(forged)})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "device_taken")
	_, err = w.chainOf(chain.AccountID(forged))
	platformtest.Expect(t, err, connect.CodeNotFound, "account_not_found")
}

func TestOneDeviceKeyAddedToTwoAccountsAtOnceBelongsToOne(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	shared := testkit.NewDevice("shared")
	var chains [2]*testkit.Chain
	var owners [2]testkit.Device
	for i := range chains {
		owners[i], chains[i] = testkit.NewDevice("owner"+strconv.Itoa(i)), testkit.NewChain(t)
		w.create(chains[i], owners[i])
	}
	links := [2]chain.SignedLink{chains[0].Sign(owners[0], testkit.AddDevice(shared)), chains[1].Sign(owners[1], testkit.AddDevice(shared))}
	var errs [2]error
	var wg sync.WaitGroup
	for i := range links {
		wg.Go(func() { errs[i] = w.send(chains[i], links[i]) })
	}
	wg.Wait()
	if (errs[0] == nil) == (errs[1] == nil) {
		t.Fatalf("exactly one account must get the key: %v, %v", errs[0], errs[1])
	}
	for _, err := range errs {
		if err != nil {
			platformtest.Expect(t, err, connect.CodeInvalidArgument, "device_taken")
		}
	}
}

func TestErasedAccountFreesItsDeviceKeys(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser))
	a, b, c := testkit.NewDevice("a"), testkit.NewDevice("b"), testkit.NewDevice("c")
	first, second := testkit.NewChain(t), testkit.NewChain(t)
	id := w.create(first, a)
	w.mustAppend(first, a, testkit.AddDevice(b))
	secondID := w.create(second, c)
	platformtest.Expect(t, w.tryAppend(second, c, testkit.AddDevice(b)), connect.CodeInvalidArgument, "device_taken")
	if err := eraser.Erase(t.Context(), id); err != nil {
		t.Fatal(err)
	}
	_, err := w.signInWith(b, nil, platformtest.Origin)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	w.mustAppend(second, c, testkit.AddDevice(b))
	res, err := w.signInWith(b, nil, platformtest.Origin)
	if err != nil || !bytes.Equal(res.GetAccountId(), secondID) {
		t.Fatalf("re-added key signs in to %x, error %v, want the new account %x", res.GetAccountId(), err, secondID)
	}
}
