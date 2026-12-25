package identity_test

import (
	"fmt"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (w *world) probe(token string) (*identityv1.ClaimKeyPackagesResponse, error) {
	return w.accounts.ClaimKeyPackages(w.as(token), &identityv1.ClaimKeyPackagesRequest{})
}

func (w *world) publish(token string, keyPackages ...string) (*identityv1.PublishKeyPackagesResponse, error) {
	w.t.Helper()
	req := &identityv1.PublishKeyPackagesRequest{}
	for _, kp := range keyPackages {
		req.KeyPackages = append(req.KeyPackages, []byte(kp))
	}
	return w.accounts.PublishKeyPackages(w.as(token), req)
}

func (w *world) mustPublish(token string, keyPackages ...string) {
	w.t.Helper()
	if _, err := w.publish(token, keyPackages...); err != nil {
		w.t.Fatal(err)
	}
}

func (w *world) claim(token string, account []byte, devices ...testkit.Device) (map[string]string, error) {
	w.t.Helper()
	req := &identityv1.ClaimKeyPackagesRequest{AccountId: account}
	for _, d := range devices {
		req.DeviceIds = append(req.DeviceIds, d.ID())
	}
	res, err := w.accounts.ClaimKeyPackages(w.as(token), req)
	if err != nil {
		return nil, err
	}
	out := map[string]string{}
	for _, kp := range res.GetKeyPackages() {
		if _, dup := out[string(kp.GetDeviceId())]; dup {
			w.t.Fatalf("two key packages for device %x in one claim", kp.GetDeviceId())
		}
		out[string(kp.GetDeviceId())] = string(kp.GetKeyPackage())
	}
	return out, nil
}

func (w *world) mustClaim(token string, account []byte, devices ...testkit.Device) map[string]string {
	w.t.Helper()
	got, err := w.claim(token, account, devices...)
	if err != nil {
		w.t.Fatal(err)
	}
	return got
}

type pair struct {
	account  []byte
	phone    testkit.Device
	desktop  testkit.Device
	chain    *testkit.Chain
	phoneTok string
	deskTok  string
}

func (w *world) pair(label string) pair {
	w.t.Helper()
	p := pair{phone: testkit.NewDevice(label + "-phone"), desktop: testkit.NewDevice(label + "-desktop"), chain: testkit.NewChain(w.t)}
	p.account = w.create(p.chain, p.phone)
	w.mustAppend(p.chain, p.phone, testkit.AddDevice(p.desktop))
	p.phoneTok, p.deskTok = w.token(p.phone, p.account), w.token(p.desktop, p.account)
	return p
}

func TestClaimHandsOutOneKeyPackagePerRequestedDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "phone-1", "phone-2")
	w.mustPublish(anna.deskTok, "desk-1", "desk-2")

	got := w.mustClaim(bob.phoneTok, anna.account, anna.phone, anna.desktop, anna.phone)
	if len(got) != 2 || got[string(anna.phone.ID())] != "phone-1" || got[string(anna.desktop.ID())] != "desk-1" {
		t.Fatalf("claim of two devices: %v, want the oldest key package of each", got)
	}
	got = w.mustClaim(bob.phoneTok, anna.account, anna.desktop)
	if len(got) != 1 || got[string(anna.desktop.ID())] != "desk-2" {
		t.Fatalf("claim of the desktop alone: %v, want its second key package", got)
	}
}

func TestEveryKeyPackageIsHandedOutOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	members := []pair{bob, w.pair("carol"), w.pair("dave"), w.pair("erin")}
	const stock, claimers = 12, 20
	var published []string
	for i := range stock {
		published = append(published, fmt.Sprintf("kp-%d", i))
	}
	w.mustPublish(anna.phoneTok, published...)

	var mu sync.Mutex
	handed := map[string]int{}
	var wg sync.WaitGroup
	for i := range claimers {
		wg.Go(func() {
			got, err := w.claim(members[i%len(members)].phoneTok, anna.account, anna.phone)
			if err != nil {
				t.Error(err)
				return
			}
			mu.Lock()
			defer mu.Unlock()
			for _, kp := range got {
				handed[kp]++
			}
		})
	}
	wg.Wait()
	if len(handed) != stock {
		t.Fatalf("%d claimers took %d distinct key packages of %d", claimers, len(handed), stock)
	}
	for kp, n := range handed {
		if n != 1 {
			t.Fatalf("%s was handed out %d times", kp, n)
		}
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); len(got) != 0 {
		t.Fatalf("an empty stock still gave %v", got)
	}
}

func TestClaimGivesNothingForARevokedKey(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.deskTok, "desk-1", "desk-2")
	w.mustAppend(anna.chain, anna.phone, testkit.Revoke(anna.desktop))

	if got := w.mustClaim(bob.phoneTok, anna.account, anna.desktop); len(got) != 0 {
		t.Fatalf("claim of a revoked key: %v, want nothing", got)
	}
	_, err := w.publish(anna.deskTok, "late")
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestClaimGivesNothingForAClosedAccount(t *testing.T) {
	t.Parallel()
	log := &eventLog{}
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, eventsModule(log))
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "phone-1")
	w.mustAppend(anna.chain, anna.phone, testkit.Close())
	log.waitFor(t, "events.identity.account_gone", 1)

	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone, anna.desktop); len(got) != 0 {
		t.Fatalf("claim of a closed account: %v, want nothing", got)
	}
	for _, token := range []string{anna.phoneTok, anna.deskTok} {
		_, err := w.probe(token)
		platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	}
}

func TestClaimGivesNothingForADeviceOfAnotherAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(bob.phoneTok, "bob-phone-1")

	if got := w.mustClaim(anna.phoneTok, anna.account, bob.phone); len(got) != 0 {
		t.Fatalf("claim of bob's key under anna's account: %v, want nothing", got)
	}
	if got := w.mustClaim(anna.phoneTok, bob.account, bob.phone); len(got) != 1 {
		t.Fatalf("bob's key package was lost to the foreign claim: %v", got)
	}
}

func TestErasedAccountHandsOutNoKeyPackages(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser))
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "phone-1")

	if err := eraser.Erase(t.Context(), anna.account); err != nil {
		t.Fatal(err)
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); len(got) != 0 {
		t.Fatalf("claim of an erased account: %v, want nothing", got)
	}
}

func TestKeyPackagesOlderThanTheirLifetimeAreNotHandedOut(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "old")

	clock.Advance(181 * 24 * time.Hour)
	bobToken := w.token(bob.phone, bob.account)
	if got := w.mustClaim(bobToken, anna.account, anna.phone); len(got) != 0 {
		t.Fatalf("claim after the lifetime: %v, want nothing", got)
	}
}

func keyPackageBatch(n int) []string {
	batch := make([]string, n)
	for i := range batch {
		batch[i] = fmt.Sprintf("kp-%d", i)
	}
	return batch
}

func TestPublishRefusesAnOversizeKeyPackage(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.pair("anna")

	_, err := w.publish(anna.phoneTok, "fine", string(make([]byte, 1280+1)))
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "key_package_invalid")
	_, err = w.publish(anna.phoneTok, "")
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "key_package_invalid")
	if res, err := w.publish(anna.phoneTok, string(make([]byte, 1280))); err != nil || res.GetStock() != 1 {
		t.Fatalf("a KeyPackage of exactly 1280 bytes: stock %d, %v, want it stored and nothing of the refused batch", res.GetStock(), err)
	}
}

func TestPublishRefusesMoreThanSixtyFourKeyPackagesAtOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.pair("anna")

	_, err := w.publish(anna.phoneTok)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "key_package_invalid")
	_, err = w.publish(anna.phoneTok, keyPackageBatch(65)...)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "key_package_invalid")
	if res, err := w.publish(anna.phoneTok, keyPackageBatch(64)...); err != nil || res.GetStock() != 64 {
		t.Fatalf("a batch of 64: stock %d, %v, want 64 and nothing of the refused batch", res.GetStock(), err)
	}
}

func TestPublishRefusesStockAboveTheDeviceCap(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.pair("anna")

	w.mustPublish(anna.phoneTok, keyPackageBatch(64)...)
	if res, err := w.publish(anna.phoneTok, keyPackageBatch(64)...); err != nil || res.GetStock() != 128 {
		t.Fatalf("second batch: stock %d, %v, want 128", res.GetStock(), err)
	}
	_, err := w.publish(anna.phoneTok, "over the stock")
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_quota")
	if res, err := w.publish(anna.deskTok, "desk-1"); err != nil || res.GetStock() != 1 {
		t.Fatalf("another device of the account: stock %d, %v, want its own count", res.GetStock(), err)
	}
}

func TestClaimNamesAtMostSixteenDevices(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.pair("anna")
	devices := make([]testkit.Device, 17)
	for i := range devices {
		devices[i] = testkit.NewDevice(fmt.Sprintf("d%d", i))
	}
	_, err := w.claim(anna.phoneTok, anna.account, devices...)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "claim_too_wide")
	if _, err := w.claim(anna.phoneTok, anna.account, devices[:16]...); err != nil {
		t.Fatal(err)
	}
}

func TestKeyPackageCallsNeedASession(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	_, err := w.accounts.PublishKeyPackages(t.Context(), &identityv1.PublishKeyPackagesRequest{KeyPackages: [][]byte{[]byte("kp")}})
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	_, err = w.accounts.ClaimKeyPackages(t.Context(), &identityv1.ClaimKeyPackagesRequest{})
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestClaimsAreRateLimitedPerDevice(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	anna, bob := w.pair("anna"), w.pair("bob")
	ghost := testkit.NewDevice("ghost")
	for range 60 {
		w.mustClaim(bob.phoneTok, anna.account, ghost)
	}
	_, err := w.claim(bob.phoneTok, anna.account, ghost)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")
	w.mustClaim(bob.deskTok, anna.account, ghost)
	clock.Advance(time.Second)
	w.mustClaim(bob.phoneTok, anna.account, ghost)
}

func TestOneMemberCannotClaimADevicesStockEmpty(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	anna, bob, carol := w.pair("anna"), w.pair("bob"), w.pair("carol")
	w.mustPublish(anna.phoneTok, keyPackageBatch(64)...)
	w.mustPublish(anna.deskTok, "desk-1")

	for i := range 16 {
		got := w.mustClaim(bob.phoneTok, anna.account, anna.phone)
		if want := fmt.Sprintf("kp-%d", i); got[string(anna.phone.ID())] != want {
			t.Fatalf("claim %d: %v, want %s", i, got, want)
		}
	}
	_, err := w.claim(bob.phoneTok, anna.account, anna.phone)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")
	if wait := platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"]; wait != "3600000" {
		t.Fatalf("retry_after_ms %q, want the rest of the one hour window", wait)
	}
	_, err = w.claim(bob.deskTok, anna.account, anna.phone)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")

	got := w.mustClaim(carol.phoneTok, anna.account, anna.phone)
	if got[string(anna.phone.ID())] != "kp-16" {
		t.Fatalf("another member after the refusal: %v, want the next key package, none lost to the refused claim", got)
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.desktop); got[string(anna.desktop.ID())] != "desk-1" {
		t.Fatalf("the limit of one device blocked another device: %v", got)
	}
}

func TestRefusedClaimOfSeveralDevicesTakesNothing(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, keyPackageBatch(32)...)
	w.mustPublish(anna.deskTok, keyPackageBatch(32)...)
	for range 16 {
		w.mustClaim(bob.phoneTok, anna.account, anna.phone)
	}

	_, err := w.claim(bob.phoneTok, anna.account, anna.desktop, anna.phone)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.desktop); got[string(anna.desktop.ID())] != "kp-0" {
		t.Fatalf("the desktop after a refused claim: %v, want its first key package untouched", got)
	}
}

func TestAnAccountClaimsItsOwnDevicesStockPastTheWindowCap(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	anna := w.pair("anna")
	w.mustPublish(anna.deskTok, keyPackageBatch(64)...)
	for i := range 50 {
		got := w.mustClaim(anna.phoneTok, anna.account, anna.desktop)
		if want := fmt.Sprintf("kp-%d", i); got[string(anna.desktop.ID())] != want {
			t.Fatalf("own claim %d: %v, want %s", i, got, want)
		}
		if i%30 == 29 {
			clock.Advance(time.Minute)
		}
	}
}

func TestClaimLimitOfAMemberResetsAfterTheWindow(t *testing.T) {
	t.Parallel()
	clock := &fakeClock{now: time.Now()}
	w := newWorldOn(t, tuned(t, nil), clock)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, keyPackageBatch(64)...)
	for range 16 {
		w.mustClaim(bob.phoneTok, anna.account, anna.phone)
	}
	_, err := w.claim(bob.phoneTok, anna.account, anna.phone)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")

	clock.Advance(59 * time.Minute)
	bobToken := w.token(bob.phone, bob.account)
	_, err = w.claim(bobToken, anna.account, anna.phone)
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "key_package_claim_rate_limited")

	clock.Advance(time.Minute)
	if got := w.mustClaim(bobToken, anna.account, anna.phone); got[string(anna.phone.ID())] != "kp-16" {
		t.Fatalf("claim after the window: %v, want the next key package", got)
	}
}

func TestCloseEndsSessionsAndDropsKeyPackages(t *testing.T) {
	t.Parallel()
	log := &eventLog{}
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, eventsModule(log))
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "phone-1")
	w.mustAppend(anna.chain, anna.phone, testkit.Close())
	log.waitFor(t, "events.identity.account_gone", 1)

	for _, token := range []string{anna.phoneTok, anna.deskTok} {
		_, err := w.probe(token)
		platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
	}
	for _, d := range []testkit.Device{anna.phone, anna.desktop} {
		if _, err := w.signIn(d, anna.account); err == nil {
			t.Fatal("a device of a closed account signed in")
		}
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); len(got) != 0 {
		t.Fatalf("closed account hands out %v", got)
	}
}
