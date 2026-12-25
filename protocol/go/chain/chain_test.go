package chain_test

import (
	"bytes"
	"crypto/sha256"
	"errors"
	"testing"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/chain"
)

func ruleOf(t *testing.T, err error) chain.Rule {
	t.Helper()
	var v *chain.Violation
	if !errors.As(err, &v) {
		t.Fatalf("got %v, want a chain violation", err)
	}
	return v.Rule
}

func TestOpenAcceptsSignedLink(t *testing.T) {
	t.Parallel()
	a := newActor(t, "a")
	sl := newScript(t).sign(a, genesis(a))
	link, err := chain.Open(sl)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(link.GetGenesis().GetDevice().GetSignKey(), a.id()) {
		t.Fatal("opened link names another device")
	}
}

func TestOpenRejectsAnyTamperedByte(t *testing.T) {
	t.Parallel()
	a, b := newActor(t, "a"), newActor(t, "b")
	good := newScript(t).sign(a, genesis(a))
	for name, mutate := range map[string]func(*chain.SignedLink){
		"link":   func(s *chain.SignedLink) { s.Link[len(s.Link)-1] ^= 1 },
		"sig":    func(s *chain.SignedLink) { s.Sig[0] ^= 1 },
		"signer": func(s *chain.SignedLink) { s.Signer = b.id() },
	} {
		sl := chain.SignedLink{Link: bytes.Clone(good.Link), Signer: bytes.Clone(good.Signer), Sig: bytes.Clone(good.Sig)}
		mutate(&sl)
		if _, err := chain.Open(sl); ruleOf(t, err) != chain.RuleSignature {
			t.Errorf("tampered %s: got %v, want %s", name, err, chain.RuleSignature)
		}
	}
}

func TestOpenVerifiesBeforeParsing(t *testing.T) {
	t.Parallel()
	a := newActor(t, "a")
	garbage := []byte{0xff, 0xff, 0xff, 0xff}
	unsigned := chain.SignedLink{Link: garbage, Signer: a.id(), Sig: make([]byte, 64)}
	if _, err := chain.Open(unsigned); ruleOf(t, err) != chain.RuleSignature {
		t.Errorf("unsigned garbage: got %v, want a signature violation, not a parse error", err)
	}
	signed := chain.SignedLink{Link: garbage, Signer: a.id(), Sig: protocol.SignBytes(chain.ContextLink, a.key, garbage)}
	if _, err := chain.Open(signed); ruleOf(t, err) != chain.RuleMalformed {
		t.Errorf("signed garbage: got %v, want a malformed violation", err)
	}
}

func TestSignatureIsBoundToTheLinkContext(t *testing.T) {
	t.Parallel()
	a := newActor(t, "a")
	sl := newScript(t).sign(a, genesis(a))
	sl.Sig = protocol.SignBytes(protocol.ContextFeedOp, a.key, sl.Link)
	if _, err := chain.Open(sl); ruleOf(t, err) != chain.RuleSignature {
		t.Fatalf("got %v, want a signature made for another context to fail", err)
	}
}

func TestAccountIDIsHashOfGenesisAndPrevIsHashOfHead(t *testing.T) {
	t.Parallel()
	a, b := newActor(t, "a"), newActor(t, "b")
	s := newScript(t).add(a, genesis(a)).add(a, addDevice(b))
	state, err := chain.Validate(s.links)
	if err != nil {
		t.Fatal(err)
	}
	genesisSum := sha256.Sum256(s.links[0].Link)
	if !bytes.Equal(state.AccountID(), genesisSum[:]) || !bytes.Equal(chain.AccountID(s.links[0]), genesisSum[:]) {
		t.Fatal("account id is not the SHA-256 of the genesis link")
	}
	seq, head := state.Head()
	headSum := sha256.Sum256(s.links[1].Link)
	if seq != 1 || !bytes.Equal(head, headSum[:]) {
		t.Fatalf("head %d %x, want 1 %x", seq, head, headSum)
	}
}

func TestFailedAppendLeavesStateUnchanged(t *testing.T) {
	t.Parallel()
	a, b, c := newActor(t, "a"), newActor(t, "b"), newActor(t, "c")
	s := newScript(t).add(a, genesis(a)).add(a, addDevice(b))
	state, err := chain.Validate(s.links)
	if err != nil {
		t.Fatal(err)
	}
	if err := state.Append(s.sign(c, addDevice(c))); err == nil {
		t.Fatal("a stranger added itself")
	}
	if state.ActiveCount() != 2 {
		t.Fatalf("active %d, want 2", state.ActiveCount())
	}
	if err := state.Append(s.sign(a, addDevice(c))); err != nil {
		t.Fatalf("valid link after a failed one: %v", err)
	}
}
