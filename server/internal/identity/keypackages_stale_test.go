package identity_test

import (
	"testing"
	"time"

	"google.golang.org/protobuf/types/known/timestamppb"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
)

func TestDeleteStaleKeyPackagesRemovesOnlyOlderStockOfTheCaller(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "old-1", "old-2")
	w.mustPublish(anna.deskTok, "desk-old")
	w.clock.Advance(31 * 24 * time.Hour)
	bobTok := w.token(bob.phone, bob.account)
	phoneTok := w.token(anna.phone, anna.account)
	w.mustPublish(phoneTok, "fresh-1")

	res, err := w.accounts.DeleteStaleKeyPackages(w.as(phoneTok), &identityv1.DeleteStaleKeyPackagesRequest{
		CreatedBefore: timestamppb.New(w.clock.Now().Add(-30 * 24 * time.Hour)),
	})
	if err != nil {
		t.Fatal(err)
	}
	if res.GetDeleted() != 2 || res.GetStock() != 1 {
		t.Fatalf("deleted %d, stock %d, want 2 and 1", res.GetDeleted(), res.GetStock())
	}
	if got := w.mustClaim(bobTok, anna.account, anna.phone); got[string(anna.phone.ID())] != "fresh-1" {
		t.Fatalf("claim after replacement: %v, want the fresh key package", got)
	}
	if got := w.mustClaim(bobTok, anna.account, anna.desktop); got[string(anna.desktop.ID())] != "desk-old" {
		t.Fatalf("the desktop's stock changed by the phone's call: %v", got)
	}
}
