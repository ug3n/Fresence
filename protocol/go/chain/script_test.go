package chain_test

import (
	"crypto/ed25519"
	"crypto/sha256"
	"testing"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"

	"github.com/ug3n/Fresence/protocol/go/chain"
)

type actor struct {
	key ed25519.PrivateKey
}

func newActor(tb testing.TB, label string) actor {
	tb.Helper()
	seed := sha256.Sum256([]byte("fresence-chain-vectors/" + label))
	return actor{key: ed25519.NewKeyFromSeed(seed[:])}
}

func (a actor) id() []byte {
	pub, _ := a.key.Public().(ed25519.PublicKey)
	return pub
}

func (a actor) device() *identityv1.Device {
	return &identityv1.Device{SignKey: a.id()}
}

type build func(*script, *identityv1.Link)

func plain(f func(*identityv1.Link)) build {
	return func(_ *script, l *identityv1.Link) { f(l) }
}

func genesis(a actor) build {
	return plain(func(l *identityv1.Link) {
		l.Body = &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{Device: a.device()}}
	})
}

func addDevice(a actor) build {
	return addDeviceCoSig(a, func(s *script) []byte { return chain.CoSign(s.accountID(), a.key) })
}

func addDeviceCoSig(a actor, coSig func(s *script) []byte) build {
	return func(s *script, l *identityv1.Link) {
		l.Body = &identityv1.Link_AddDevice{AddDevice: &identityv1.AddDevice{Device: a.device(), CoSig: coSig(s)}}
	}
}

func revoke(a actor) build {
	return plain(func(l *identityv1.Link) {
		l.Body = &identityv1.Link_RevokeDevice{RevokeDevice: &identityv1.RevokeDevice{DeviceId: a.id()}}
	})
}

func closeAccount() build {
	return plain(func(l *identityv1.Link) {
		l.Body = &identityv1.Link_Close{Close: &identityv1.Close{}}
	})
}

type script struct {
	t     testing.TB
	links []chain.SignedLink
}

func newScript(tb testing.TB) *script {
	tb.Helper()
	return &script{t: tb}
}

func (s *script) accountID() []byte {
	if len(s.links) == 0 {
		return nil
	}
	return chain.AccountID(s.links[0])
}

func (s *script) next() *identityv1.Link {
	l := &identityv1.Link{Seq: uint64(len(s.links))}
	if n := len(s.links); n > 0 {
		l.Prev = chain.Hash(s.links[n-1].Link)
	}
	return l
}

func (s *script) sign(signer actor, steps ...build) chain.SignedLink {
	s.t.Helper()
	link := s.next()
	for _, step := range steps {
		step(s, link)
	}
	sl, err := chain.Sign(link, signer.key)
	if err != nil {
		s.t.Fatal(err)
	}
	return sl
}

func (s *script) add(signer actor, steps ...build) *script {
	s.t.Helper()
	s.links = append(s.links, s.sign(signer, steps...))
	return s
}

func (s *script) addSigned(sl chain.SignedLink) *script {
	s.links = append(s.links, sl)
	return s
}
