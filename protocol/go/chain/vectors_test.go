package chain_test

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"errors"
	"flag"
	"go/ast"
	"go/parser"
	"go/token"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"testing"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"google.golang.org/protobuf/encoding/protowire"

	protocol "github.com/ug3n/Fresence/protocol/go"
	"github.com/ug3n/Fresence/protocol/go/chain"
)

var update = flag.Bool("update", false, "rewrite testdata/vectors/chain from the Go code")

const vectorDir = "../../tests/testdata/vectors/chain"

var enc = base64.RawURLEncoding

type vecLink struct {
	Link   string `json:"link"`
	Signer string `json:"signer"`
	Sig    string `json:"sig"`
}

// A valid vector lists the active devices after its chain; an invalid one names the rule its
// last link breaks, every link before it is valid.
type vector struct {
	Name   string    `json:"name"`
	Links  []vecLink `json:"links"`
	Rule   string    `json:"rule,omitempty"`
	Active []string  `json:"active,omitempty"`
}

func encodeLinks(links []chain.SignedLink) []vecLink {
	out := make([]vecLink, len(links))
	for i, l := range links {
		out[i] = vecLink{Link: enc.EncodeToString(l.Link), Signer: enc.EncodeToString(l.Signer), Sig: enc.EncodeToString(l.Sig)}
	}
	return out
}

func decodeLinks(t *testing.T, in []vecLink) []chain.SignedLink {
	t.Helper()
	dec := func(s string) []byte {
		b, err := enc.DecodeString(s)
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	out := make([]chain.SignedLink, len(in))
	for i, l := range in {
		out[i] = chain.SignedLink{Link: dec(l.Link), Signer: dec(l.Signer), Sig: dec(l.Sig)}
	}
	return out
}

func ids(actors ...actor) []string {
	raw := make([][]byte, len(actors))
	for i, a := range actors {
		raw[i] = a.id()
	}
	slices.SortFunc(raw, bytes.Compare)
	out := make([]string, len(raw))
	for i, r := range raw {
		out[i] = enc.EncodeToString(r)
	}
	return out
}

func valid(name string, s *script, active ...actor) vector {
	return vector{Name: name, Links: encodeLinks(s.links), Active: ids(active...)}
}

func invalid(name string, rule chain.Rule, s *script) vector {
	return vector{Name: name, Links: encodeLinks(s.links), Rule: string(rule)}
}

func validVectors(t *testing.T) []vector {
	t.Helper()
	a, b, c, d := newActor(t, "a"), newActor(t, "b"), newActor(t, "c"), newActor(t, "d")
	return []vector{
		valid("genesis_only", newScript(t).add(a, genesis(a)), a),
		valid("add_device", newScript(t).add(a, genesis(a)).add(a, addDevice(b)), a, b),
		valid("revoke_other_then_continue", newScript(t).add(a, genesis(a)).add(a, addDevice(b)).
			add(b, revoke(a)).add(b, addDevice(c)), b, c),
		valid("revoke_self_with_peer", newScript(t).add(a, genesis(a)).add(a, addDevice(b)).add(a, revoke(a)), b),
		valid("three_devices", newScript(t).add(a, genesis(a)).add(a, addDevice(b)).add(b, addDevice(c)), a, b, c),
		valid("add_by_revoked_peers_replacement", newScript(t).add(a, genesis(a)).add(a, addDevice(b)).
			add(a, revoke(a)).add(b, addDevice(d)), b, d),
		valid("close", newScript(t).add(a, genesis(a)).add(a, closeAccount()), a),
	}
}

func unknownBody(l *identityv1.Link) {
	l.ProtoReflect().SetUnknown(protowire.AppendVarint(protowire.AppendTag(nil, 99, protowire.VarintType), 1))
}

func invalidVectors(t *testing.T) []vector {
	t.Helper()
	a, b, c, d := newActor(t, "a"), newActor(t, "b"), newActor(t, "c"), newActor(t, "d")
	two := func() *script { return newScript(t).add(a, genesis(a)).add(a, addDevice(b)) }
	tampered := func() chain.SignedLink {
		s := two()
		sl := s.sign(a, revoke(b))
		sl.Sig[0] ^= 1
		return sl
	}()
	badKeyLen := plain(func(l *identityv1.Link) {
		l.Body = &identityv1.Link_AddDevice{AddDevice: &identityv1.AddDevice{Device: &identityv1.Device{SignKey: make([]byte, 31)}}}
	})
	genesisByB := plain(func(l *identityv1.Link) {
		l.Body = &identityv1.Link_Genesis{Genesis: &identityv1.Genesis{Device: a.device()}}
	})
	feature := plain(func(l *identityv1.Link) { l.RequiredFeatures = []string{"future-feature"} })
	seq := plain(func(l *identityv1.Link) { l.Seq += 4 })
	prev := plain(func(l *identityv1.Link) { l.Prev = make([]byte, chain.HashSize) })
	genesisSeq := plain(func(l *identityv1.Link) { l.Seq = 3 })
	genesisPrev := plain(func(l *identityv1.Link) { l.Prev = make([]byte, chain.HashSize) })
	coSigBy := func(signer actor) build {
		return addDeviceCoSig(c, func(s *script) []byte { return chain.CoSign(s.accountID(), signer.key) })
	}
	otherAccount := func(s *script) []byte { return chain.CoSign(chain.Hash([]byte("another account")), c.key) }
	otherContext := func(s *script) []byte {
		return protocol.SignBytes(chain.ContextLink, c.key, chain.CoSigMessage(s.accountID(), c.id()))
	}
	return []vector{
		invalid("signature_tampered", chain.RuleSignature, two().addSigned(tampered)),
		invalid("malformed_device_key", chain.RuleMalformed, two().add(a, badKeyLen)),
		invalid("unknown_feature", chain.RuleUnknownFeature, two().add(a, addDevice(c), feature)),
		invalid("unknown_body", chain.RuleUnknownBody, two().add(a, plain(unknownBody))),
		invalid("genesis_not_first", chain.RuleGenesisFirst, newScript(t).add(a, addDevice(b))),
		invalid("genesis_twice", chain.RuleGenesisFirst, two().add(a, genesis(c))),
		invalid("genesis_signed_by_other_key", chain.RuleGenesisSigner, newScript(t).add(b, genesisByB)),
		invalid("genesis_nonzero_seq", chain.RuleSeq, newScript(t).add(a, genesis(a), genesisSeq)),
		invalid("genesis_with_prev", chain.RulePrev, newScript(t).add(a, genesis(a), genesisPrev)),
		invalid("seq_gap", chain.RuleSeq, two().add(a, addDevice(c), seq)),
		invalid("prev_not_head", chain.RulePrev, two().add(a, addDevice(c), prev)),
		invalid("link_after_close", chain.RuleClosed, two().add(a, closeAccount()).add(a, addDevice(c))),
		invalid("link_without_devices", chain.RuleEmpty, newScript(t).add(a, genesis(a)).add(a, revoke(a)).add(a, addDevice(b))),
		invalid("revoked_device_signs", chain.RuleSignerInactive, two().add(a, revoke(b)).add(b, addDevice(c))),
		invalid("close_by_revoked_device", chain.RuleSignerInactive, two().add(a, revoke(b)).add(b, closeAccount())),
		invalid("stranger_signs", chain.RuleSignerInactive, two().add(c, addDevice(d))),
		invalid("add_active_device", chain.RuleDeviceKnown, two().add(a, addDevice(b))),
		invalid("add_revoked_device", chain.RuleDeviceKnown, two().add(a, revoke(b)).add(a, addDevice(b))),
		invalid("revoke_unknown_device", chain.RuleRevokeTarget, two().add(a, revoke(c))),
		invalid("revoke_twice", chain.RuleRevokeTarget, two().add(a, revoke(b)).add(a, revoke(b))),
		invalid("co_sig_missing", chain.RuleCoSig, two().add(a, addDeviceCoSig(c, func(*script) []byte { return nil }))),
		invalid("co_sig_by_signer_not_added_key", chain.RuleCoSig, two().add(a, coSigBy(a))),
		invalid("co_sig_for_another_account", chain.RuleCoSig, two().add(a, addDeviceCoSig(c, otherAccount))),
		invalid("co_sig_in_another_context", chain.RuleCoSig, two().add(a, addDeviceCoSig(c, otherContext))),
		invalid("co_sig_tampered", chain.RuleCoSig, two().add(a, addDeviceCoSig(c, func(s *script) []byte {
			sig := chain.CoSign(s.accountID(), c.key)
			sig[0] ^= 1
			return sig
		}))),
	}
}

func readJSON(t *testing.T, name string, v any) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(vectorDir, name))
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(raw, v); err != nil {
		t.Fatal(err)
	}
}

func TestVectorFilesMatchGenerator(t *testing.T) { //nolint:paralleltest // writes files under -update
	files := map[string]any{
		"valid.json":   validVectors(t),
		"invalid.json": invalidVectors(t),
	}
	for name, v := range files {
		want, err := json.MarshalIndent(v, "", "  ")
		if err != nil {
			t.Fatal(err)
		}
		want = append(want, '\n')
		path := filepath.Join(vectorDir, name)
		if *update {
			if err := os.MkdirAll(vectorDir, 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(path, want, 0o644); err != nil {
				t.Fatal(err)
			}
			continue
		}
		got, err := os.ReadFile(path)
		if err != nil {
			t.Fatalf("%s: %v (go test ./protocol/go/chain -update)", name, err)
		}
		if !bytes.Equal(got, want) {
			t.Errorf("%s differs from the generator output (go test ./protocol/go/chain -update)", name)
		}
	}
}

func TestValidVectors(t *testing.T) {
	t.Parallel()
	var vectors []vector
	readJSON(t, "valid.json", &vectors)
	for _, v := range vectors {
		links := decodeLinks(t, v.Links)
		replayed, err := chain.Validate(links)
		if err != nil {
			t.Errorf("%s: replay: %v", v.Name, err)
			continue
		}
		appended := chain.NewState()
		for i, l := range links {
			if err := appended.Append(l); err != nil {
				t.Errorf("%s: append link %d: %v", v.Name, i, err)
			}
		}
		for label, s := range map[string]*chain.State{"replay": replayed, "append": appended} {
			var got []string
			for _, d := range s.Active() {
				got = append(got, enc.EncodeToString(d.SignKey))
			}
			if !slices.Equal(got, v.Active) {
				t.Errorf("%s: %s: active %v, want %v", v.Name, label, got, v.Active)
			}
		}
	}
}

func TestInvalidVectors(t *testing.T) {
	t.Parallel()
	var vectors []vector
	readJSON(t, "invalid.json", &vectors)
	for _, v := range vectors {
		links := decodeLinks(t, v.Links)
		s := chain.NewState()
		last := len(links) - 1
		for i, l := range links[:last] {
			if err := s.Append(l); err != nil {
				t.Fatalf("%s: link %d before the invalid one: %v", v.Name, i, err)
			}
		}
		err := s.Append(links[last])
		var violation *chain.Violation
		if !errors.As(err, &violation) || string(violation.Rule) != v.Rule {
			t.Errorf("%s: append: got %v, want rule %s", v.Name, err, v.Rule)
		}
	}
}

func TestInvalidVectorsFailReplay(t *testing.T) {
	t.Parallel()
	var vectors []vector
	readJSON(t, "invalid.json", &vectors)
	for _, v := range vectors {
		_, err := chain.Validate(decodeLinks(t, v.Links))
		var violation *chain.Violation
		if !errors.As(err, &violation) || string(violation.Rule) != v.Rule {
			t.Errorf("%s: replay: got %v, want rule %s", v.Name, err, v.Rule)
		}
	}
}

// ruleConstants reads the Rule constants from the source, so a new one cannot be forgotten.
func ruleConstants(t *testing.T) []string {
	t.Helper()
	file, err := parser.ParseFile(token.NewFileSet(), "validate.go", nil, 0)
	if err != nil {
		t.Fatal(err)
	}
	var rules []string
	for _, decl := range file.Decls {
		gen, ok := decl.(*ast.GenDecl)
		if !ok || gen.Tok != token.CONST {
			continue
		}
		for _, spec := range gen.Specs {
			vs, ok := spec.(*ast.ValueSpec)
			if !ok {
				continue
			}
			if typ, ok := vs.Type.(*ast.Ident); !ok || typ.Name != "Rule" {
				continue
			}
			for _, val := range vs.Values {
				lit, ok := val.(*ast.BasicLit)
				if !ok {
					t.Fatalf("Rule constant %v is not a string literal", vs.Names)
				}
				rule, err := strconv.Unquote(lit.Value)
				if err != nil {
					t.Fatal(err)
				}
				rules = append(rules, rule)
			}
		}
	}
	return rules
}

func TestEveryRuleHasInvalidVector(t *testing.T) {
	t.Parallel()
	var vectors []vector
	readJSON(t, "invalid.json", &vectors)
	covered := map[string]bool{}
	for _, v := range vectors {
		covered[v.Rule] = true
	}
	rules := ruleConstants(t)
	if len(rules) == 0 {
		t.Fatal("no Rule constants found in validate.go")
	}
	for _, r := range rules {
		if !covered[r] {
			t.Errorf("rule %s has no invalid vector", r)
		}
	}
	listed := map[string]bool{}
	for _, r := range chain.Rules {
		listed[string(r)] = true
	}
	for _, r := range rules {
		if !listed[r] {
			t.Errorf("rule %s is missing from chain.Rules", r)
		}
	}
}
