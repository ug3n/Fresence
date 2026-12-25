// Package testkit builds devices, signed links and sign-in proofs for the tests of identity.
package testkit

import (
	"crypto/ed25519"
	"crypto/sha256"
	"testing"

	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/chain"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
)

type Device struct {
	Key ed25519.PrivateKey
}

func NewDevice(label string) Device {
	seed := sha256.Sum256([]byte("identity-testkit/" + label))
	return Device{Key: ed25519.NewKeyFromSeed(seed[:])}
}

func (d Device) ID() []byte {
	pub, _ := d.Key.Public().(ed25519.PublicKey)
	return pub
}

func (d Device) Proto() *identityv1.Device {
	return &identityv1.Device{SignKey: d.ID()}
}

type Body func(*Chain, *identityv1.Link)

func Genesis(d Device) Body {
	return func(_ *Chain, l *identityv1.Link) {
		l.Body = &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{Device: d.Proto()}}
	}
}

func AddDevice(d Device) Body {
	return AddDeviceCoSig(d, func(c *Chain) []byte { return chain.CoSign(c.AccountID(), d.Key) })
}

func AddDeviceCoSig(d Device, coSig func(*Chain) []byte) Body {
	return func(c *Chain, l *identityv1.Link) {
		l.Body = &identityv1.Link_AddDevice{AddDevice: &identityv1.AddDevice{Device: d.Proto(), CoSig: coSig(c)}}
	}
}

func Revoke(d Device) Body {
	return func(_ *Chain, l *identityv1.Link) {
		l.Body = &identityv1.Link_RevokeDevice{RevokeDevice: &identityv1.RevokeDevice{DeviceId: d.ID()}}
	}
}

func Close() Body {
	return func(_ *Chain, l *identityv1.Link) {
		l.Body = &identityv1.Link_Close{Close: &identityv1.Close{}}
	}
}

// RequiringFeature wraps a body and adds a required feature to its link.
func RequiringFeature(feature string, body Body) Body {
	return func(c *Chain, l *identityv1.Link) {
		body(c, l)
		l.RequiredFeatures = append(l.RequiredFeatures, feature)
	}
}

// Chain builds links on the head of the links it has recorded; Sign does not record.
type Chain struct {
	tb    testing.TB
	Links []chain.SignedLink
}

func NewChain(tb testing.TB) *Chain {
	tb.Helper()
	return &Chain{tb: tb}
}

func (c *Chain) Sign(signer Device, body Body) chain.SignedLink {
	c.tb.Helper()
	link := &identityv1.Link{Seq: uint64(len(c.Links))}
	if n := len(c.Links); n > 0 {
		link.Prev = chain.Hash(c.Links[n-1].Link)
	}
	body(c, link)
	sl, err := chain.Sign(link, signer.Key)
	if err != nil {
		c.tb.Fatal(err)
	}
	return sl
}

// Add records a link the server is expected to have accepted.
func (c *Chain) Add(signer Device, body Body) *Chain {
	c.tb.Helper()
	c.Links = append(c.Links, c.Sign(signer, body))
	return c
}

func (c *Chain) Record(sl chain.SignedLink) *Chain {
	c.Links = append(c.Links, sl)
	return c
}

func (c *Chain) AccountID() []byte {
	return chain.AccountID(c.Links[0])
}

func (c *Chain) Next() uint64 {
	return uint64(len(c.Links))
}

func ToProto(l chain.SignedLink) *identityv1.SignedLink {
	return &identityv1.SignedLink{Link: l.Link, Signer: l.Signer, Sig: l.Sig}
}

func FromProto(l *identityv1.SignedLink) chain.SignedLink {
	return chain.SignedLink{Link: l.GetLink(), Signer: l.GetSigner(), Sig: l.GetSig()}
}

// Proof signs a sign-in proof of device for account and nonce, bound to origin.
func Proof(tb testing.TB, device Device, account, nonce []byte, origin string) (proof, sig []byte) {
	tb.Helper()
	raw, err := proto.Marshal(&identityv1.AuthProof{DeviceId: device.ID(), Nonce: nonce, ServerOrigin: origin, AccountId: account})
	if err != nil {
		tb.Fatal(err)
	}
	return raw, protocol.SignBytes(protocol.ContextAuth, device.Key, raw)
}
