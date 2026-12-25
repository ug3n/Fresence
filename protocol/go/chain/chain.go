// Package chain signs, verifies and validates the account chain: hash-linked signed links that
// add and revoke the devices of one account.
package chain

import (
	"bytes"
	"crypto/ed25519"
	"crypto/sha256"
	"fmt"

	"google.golang.org/protobuf/proto"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	KeySize  = ed25519.PublicKeySize
	HashSize = sha256.Size
)

// ContextLink separates link signatures from every other signature of the protocol.
const ContextLink protocol.Context = "fresence/account-link/v1"

// ContextAddDevice separates the co-signature of an added device from every other signature.
const ContextAddDevice protocol.Context = "fresence/add-device"

type SignedLink struct {
	Link   []byte
	Signer []byte
	Sig    []byte
}

// CoSigMessage is what the added device signs: account_id || device_key.
func CoSigMessage(accountID, deviceKey []byte) []byte {
	return append(bytes.Clone(accountID), deviceKey...)
}

// CoSign is the signature of the added device for AddDevice.co_sig.
func CoSign(accountID []byte, device ed25519.PrivateKey) []byte {
	pub, _ := device.Public().(ed25519.PublicKey)
	return protocol.SignBytes(ContextAddDevice, device, CoSigMessage(accountID, pub))
}

// Sign serializes link deterministically and signs it with the device key.
func Sign(link *identityv1.Link, signer ed25519.PrivateKey) (SignedLink, error) {
	raw, err := proto.MarshalOptions{Deterministic: true}.Marshal(link)
	if err != nil {
		return SignedLink{}, fmt.Errorf("chain: marshal link: %w", err)
	}
	pub, _ := signer.Public().(ed25519.PublicKey)
	return SignedLink{
		Link:   raw,
		Signer: pub,
		Sig:    protocol.SignBytes(ContextLink, signer, raw),
	}, nil
}

// Open checks the signer's signature and only then parses the link.
func Open(s SignedLink) (*identityv1.Link, error) {
	if !protocol.VerifyBytes(ContextLink, s.Signer, s.Link, s.Sig) {
		return nil, violate(RuleSignature, "signature does not verify under the signer")
	}
	link := &identityv1.Link{}
	if err := proto.Unmarshal(s.Link, link); err != nil {
		return nil, violate(RuleMalformed, err.Error())
	}
	return link, nil
}

// AccountID commits to the first device: the SHA-256 of the genesis link bytes.
func AccountID(genesis SignedLink) []byte {
	return Hash(genesis.Link)
}

// Hash is what the next link's prev holds.
func Hash(link []byte) []byte {
	sum := sha256.Sum256(link)
	return sum[:]
}
