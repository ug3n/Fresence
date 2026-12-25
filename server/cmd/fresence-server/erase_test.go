package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/hex"
	"strings"
	"testing"

	"go.uber.org/fx"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"

	"github.com/ug3n/Fresence/protocol/go/chain"
)

func TestEraseAccountKeepsTheChainServedWithTheErasedMark(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	app := platformtest.App(t, identity.Module, fx.Populate(&eraser))
	accounts := identityv1connect.NewAccountServiceClient(app.Client)
	genesis := genesisOf(t)
	created, err := accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: genesis})
	if err != nil {
		t.Fatal(err)
	}
	id := hex.EncodeToString(created.GetAccountId())

	if err := eraseAccount(t.Context(), eraser, id); err != nil {
		t.Fatal(err)
	}
	got, err := accounts.GetChain(t.Context(), &identityv1.GetChainRequest{AccountId: created.GetAccountId()})
	if err != nil || !got.GetErased() || len(got.GetLinks()) != 1 {
		t.Fatalf("chain after erase: %v %v, want the genesis link with the erased mark", got, err)
	}
}

func genesisOf(t *testing.T) *identityv1.SignedLink {
	t.Helper()
	pub, key, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	link := &identityv1.Link{Body: &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{
		Device: &identityv1.Device{SignKey: pub},
	}}}
	signed, err := chain.Sign(link, key)
	if err != nil {
		t.Fatal(err)
	}
	return &identityv1.SignedLink{Link: signed.Link, Signer: signed.Signer, Sig: signed.Sig}
}

func TestEraseUnknownAccountFailsNamingIt(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	platformtest.App(t, identity.Module, fx.Populate(&eraser))
	unknown := hex.EncodeToString(chain.Hash([]byte("nobody")))
	err := eraseAccount(t.Context(), eraser, unknown)
	if err == nil || !strings.Contains(err.Error(), unknown) {
		t.Fatalf("got %v, want an error naming %s", err, unknown)
	}
	if err := eraseAccount(t.Context(), eraser, "not-hex"); err == nil {
		t.Fatal("a malformed id was accepted")
	}
}
