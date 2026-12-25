package identity_test

import (
	"bytes"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestErasedAccountChainIsStillServedWithTheErasedMark(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser))
	anna := w.pair("anna")
	w.mustAppend(anna.chain, anna.phone, testkit.Revoke(anna.desktop))

	live, err := w.accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: anna.account})
	if err != nil || live.GetErased() || len(live.GetLinks()) != 3 {
		t.Fatalf("chain before the erase: %d links, erased %v, %v", len(live.GetLinks()), live.GetErased(), err)
	}
	if err := eraser.Erase(t.Context(), anna.account); err != nil {
		t.Fatal(err)
	}

	res, err := w.accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: anna.account})
	if err != nil {
		t.Fatal(err)
	}
	if !res.GetErased() {
		t.Fatal("the chain of an erased account carries no erased mark")
	}
	if len(res.GetLinks()) != 3 {
		t.Fatalf("erased account serves %d links, want its 3 signed links", len(res.GetLinks()))
	}
	for i, l := range res.GetLinks() {
		if !bytes.Equal(l.GetLink(), anna.chain.Links[i].Link) || !bytes.Equal(l.GetSig(), anna.chain.Links[i].Sig) {
			t.Fatalf("link %d changed by the erase", i)
		}
	}
	if _, err := chain.Validate(linksOf(res)); err != nil {
		t.Fatalf("the served chain of the erased account does not validate: %v", err)
	}
	afterOne := uint64(1)
	tail, err := w.accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: anna.account, AfterSeq: &afterOne})
	if err != nil || !tail.GetErased() || len(tail.GetLinks()) != 1 {
		t.Fatalf("tail after seq 1: %d links, erased %v, %v", len(tail.GetLinks()), tail.GetErased(), err)
	}
}

func TestErasedAccountAcceptsNoMoreLinksAndCannotBeCreatedAgain(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser))
	anna := w.pair("anna")
	if err := eraser.Erase(t.Context(), anna.account); err != nil {
		t.Fatal(err)
	}

	platformtest.Expect(t, w.tryAppend(anna.chain, anna.phone, testkit.AddDevice(testkit.NewDevice("late"))), connect.CodeNotFound, "account_not_found")
	_, err := w.accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: testkit.ToProto(anna.chain.Links[0])})
	platformtest.Expect(t, err, connect.CodeFailedPrecondition, "account_erased")
	_, err = w.probe(anna.phoneTok)
	platformtest.Expect(t, err, connect.CodeUnauthenticated, "")
}

func TestUnknownAccountChainIsNotFound(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	_, err := w.accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: bytes.Repeat([]byte{7}, 32)})
	platformtest.Expect(t, err, connect.CodeNotFound, "account_not_found")
}

func linksOf(res *identityv1.GetChainResponse) []chain.SignedLink {
	out := make([]chain.SignedLink, len(res.GetLinks()))
	for i, l := range res.GetLinks() {
		out[i] = testkit.FromProto(l)
	}
	return out
}
