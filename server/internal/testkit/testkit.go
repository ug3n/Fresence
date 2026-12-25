// Package testkit builds actors and chain links for the tests of every context. It is test support:
// production code must not import it, and it imports no context.
package testkit

import (
	"crypto/ecdh"
	"crypto/ed25519"
	"crypto/sha256"
	"testing"

	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
)

// Actor is one device of one account. Genesis registers the account of the first device in identity;
// Sibling is another device of the same account.
type Actor struct {
	Key     ed25519.PrivateKey
	DH      *ecdh.PrivateKey
	Account []byte
	genesis chain.SignedLink
}

func NewActor(tb testing.TB, label string) Actor {
	tb.Helper()
	a := Actor{}
	a.Key, a.DH = newDevice(tb, label)
	link := &identityv1.Link{Body: &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{Device: a.proto()}}}
	genesis, err := chain.Sign(link, a.Key)
	if err != nil {
		tb.Fatal(err)
	}
	a.genesis = genesis
	a.Account = chain.AccountID(genesis)
	return a
}

func seed(label string) []byte {
	sum := sha256.Sum256([]byte("testkit/" + label))
	return sum[:]
}

func newDevice(tb testing.TB, label string) (ed25519.PrivateKey, *ecdh.PrivateKey) {
	tb.Helper()
	dh, err := ecdh.X25519().NewPrivateKey(seed(label + "/dh"))
	if err != nil {
		tb.Fatal(err)
	}
	return ed25519.NewKeyFromSeed(seed(label)), dh
}

// Sibling is a second device of the actor's account.
func (a Actor) Sibling(tb testing.TB, label string) Actor {
	tb.Helper()
	s := Actor{Account: a.Account, genesis: a.genesis}
	s.Key, s.DH = newDevice(tb, label)
	return s
}

func (a Actor) Device() []byte {
	pub, _ := a.Key.Public().(ed25519.PublicKey)
	return pub
}

func (a Actor) proto() *identityv1.Device {
	return &identityv1.Device{SignKey: a.Device()}
}

func (a Actor) Genesis() *identityv1.SignedLink { return LinkToProto(a.genesis) }

func LinkToProto(l chain.SignedLink) *identityv1.SignedLink {
	return &identityv1.SignedLink{Link: l.Link, Signer: l.Signer, Sig: l.Sig}
}

// AddDeviceLink is the chain link by which a adds the device of other, on top of the chain head.
func (a Actor) AddDeviceLink(tb testing.TB, other Actor, seq uint64, prevLink []byte) chain.SignedLink {
	tb.Helper()
	link := &identityv1.Link{
		Seq: seq, Prev: chain.Hash(prevLink),
		Body: &identityv1.Link_AddDevice{AddDevice: &identityv1.AddDevice{Device: other.proto(), CoSig: chain.CoSign(a.Account, other.Key)}},
	}
	return a.sign(tb, link)
}

// RevokeLink is the chain link by which a revokes the device of other.
func (a Actor) RevokeLink(tb testing.TB, other Actor, seq uint64, prevLink []byte) chain.SignedLink {
	tb.Helper()
	link := &identityv1.Link{
		Seq: seq, Prev: chain.Hash(prevLink),
		Body: &identityv1.Link_RevokeDevice{RevokeDevice: &identityv1.RevokeDevice{DeviceId: other.Device()}},
	}
	return a.sign(tb, link)
}

// CloseLink is the chain link by which a closes its account.
func (a Actor) CloseLink(tb testing.TB, seq uint64, prevLink []byte) chain.SignedLink {
	tb.Helper()
	link := &identityv1.Link{Seq: seq, Prev: chain.Hash(prevLink), Body: &identityv1.Link_Close{Close: &identityv1.Close{}}}
	return a.sign(tb, link)
}

func (a Actor) sign(tb testing.TB, link *identityv1.Link) chain.SignedLink {
	tb.Helper()
	signed, err := chain.Sign(link, a.Key)
	if err != nil {
		tb.Fatal(err)
	}
	return signed
}
