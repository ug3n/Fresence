package identity_test

import (
	"testing"

	"connectrpc.com/connect/v2"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (w *world) publishLastResort(token, lastResort string, keyPackages ...string) error {
	w.t.Helper()
	req := &identityv1.PublishKeyPackagesRequest{LastResortKeyPackage: []byte(lastResort)}
	for _, kp := range keyPackages {
		req.KeyPackages = append(req.KeyPackages, []byte(kp))
	}
	_, err := w.accounts.PublishKeyPackages(w.as(token), req)
	return err
}

func TestEmptyStockClaimGivesTheLastResortKeyPackageAndKeepsIt(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	if err := w.publishLastResort(anna.phoneTok, "phone-lr"); err != nil {
		t.Fatal(err)
	}
	for range 3 {
		got := w.mustClaim(bob.phoneTok, anna.account, anna.phone)
		if len(got) != 1 || got[string(anna.phone.ID())] != "phone-lr" {
			t.Fatalf("claim of a device with only a last-resort key package: %v, want it every time", got)
		}
	}
}

func TestClaimPrefersTheOneUseStockOverTheLastResortKeyPackage(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	if err := w.publishLastResort(anna.phoneTok, "phone-lr", "phone-1"); err != nil {
		t.Fatal(err)
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); got[string(anna.phone.ID())] != "phone-1" {
		t.Fatalf("first claim %v, want the one-use key package", got)
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); got[string(anna.phone.ID())] != "phone-lr" {
		t.Fatalf("claim of an empty stock %v, want the last-resort key package", got)
	}
}

func TestPublishReplacesTheLastResortKeyPackage(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	for _, lr := range []string{"phone-lr-1", "phone-lr-2"} {
		if err := w.publishLastResort(anna.phoneTok, lr); err != nil {
			t.Fatal(err)
		}
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.phone); got[string(anna.phone.ID())] != "phone-lr-2" {
		t.Fatalf("claim %v, want the newest last-resort key package", got)
	}
}

func TestLastResortKeyPackageIsPerDeviceAndNotCountedInTheStock(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	req := &identityv1.PublishKeyPackagesRequest{LastResortKeyPackage: []byte("phone-lr"), KeyPackages: [][]byte{[]byte("phone-1")}}
	res, err := w.accounts.PublishKeyPackages(w.as(anna.phoneTok), req)
	if err != nil {
		t.Fatal(err)
	}
	if res.GetStock() != 1 {
		t.Fatalf("stock %d, want 1: the last-resort key package is not one-use stock", res.GetStock())
	}
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.desktop); len(got) != 0 {
		t.Fatalf("the desktop got %v from the phone's last-resort key package", got)
	}
}

func TestClaimGivesNoLastResortKeyPackageOfARevokedDevice(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	if err := w.publishLastResort(anna.deskTok, "desk-lr"); err != nil {
		t.Fatal(err)
	}
	w.mustAppend(anna.chain, anna.phone, testkit.Revoke(anna.desktop))
	if got := w.mustClaim(bob.phoneTok, anna.account, anna.desktop); len(got) != 0 {
		t.Fatalf("a revoked device handed out %v", got)
	}
}

func TestPublishWithNeitherKeyPackageNorLastResortIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna := w.pair("anna")
	_, err := w.accounts.PublishKeyPackages(w.as(anna.phoneTok), &identityv1.PublishKeyPackagesRequest{})
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "key_package_invalid")
}
