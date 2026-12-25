package chain_test

import (
	"errors"
	"fmt"
	"slices"
	"testing"

	"pgregory.net/rapid"

	"github.com/ug3n/Fresence/protocol/go/chain"
)

// chainMachine drives random valid operations and keeps its own model of the active devices.
type chainMachine struct {
	t      *testing.T
	script *script
	state  *chain.State
	all    []actor
	active []actor
	gone   []actor
	spent  int
}

func (m *chainMachine) newDevice() actor {
	m.spent++
	a := newActor(m.t, fmt.Sprintf("rapid-%d", m.spent))
	m.all = append(m.all, a)
	return a
}

func (m *chainMachine) apply(sl chain.SignedLink) error {
	m.script.addSigned(sl)
	return m.state.Append(sl)
}

func (m *chainMachine) pick(rt *rapid.T, label string) actor {
	return m.active[rapid.IntRange(0, len(m.active)-1).Draw(rt, label)]
}

func (m *chainMachine) add(rt *rapid.T) {
	signer, fresh := m.pick(rt, "signer"), m.newDevice()
	if err := m.apply(m.script.sign(signer, addDevice(fresh))); err != nil {
		rt.Fatalf("add by an active device rejected: %v", err)
	}
	m.active = append(m.active, fresh)
}

func (m *chainMachine) revoke(rt *rapid.T) {
	if len(m.active) < 2 {
		rt.Skip()
	}
	signer, target := m.pick(rt, "signer"), m.pick(rt, "target")
	if err := m.apply(m.script.sign(signer, revoke(target))); err != nil {
		rt.Fatalf("revoke by an active device rejected: %v", err)
	}
	m.active = slices.DeleteFunc(m.active, func(a actor) bool { return string(a.id()) == string(target.id()) })
	m.gone = append(m.gone, target)
}

func (m *chainMachine) revokedDeviceCannotSign(rt *rapid.T) {
	if len(m.gone) == 0 || len(m.active) == 0 {
		rt.Skip()
	}
	gone := m.gone[rapid.IntRange(0, len(m.gone)-1).Draw(rt, "gone")]
	err := m.state.Append(m.script.sign(gone, addDevice(m.newDevice())))
	var v *chain.Violation
	if !errors.As(err, &v) || v.Rule != chain.RuleSignerInactive {
		rt.Fatalf("link by a revoked device: got %v, want %s", err, chain.RuleSignerInactive)
	}
}

func (m *chainMachine) check(rt *rapid.T) {
	if got := m.state.ActiveCount(); got != len(m.active) {
		rt.Fatalf("state has %d active devices, model %d", got, len(m.active))
	}
	for _, a := range m.active {
		if !m.state.IsActive(a.id()) {
			rt.Fatal("a model device is not active in the state")
		}
	}
	if _, err := chain.Validate(m.script.links); err != nil {
		rt.Fatalf("replay of the built chain: %v", err)
	}
}

func TestRandomValidOperationsNeverBreakTheValidator(t *testing.T) {
	t.Parallel()
	rapid.Check(t, func(rt *rapid.T) {
		first := newActor(t, "rapid-0")
		m := &chainMachine{t: t, script: newScript(t), state: chain.NewState(), all: []actor{first}, active: []actor{first}}
		if err := m.apply(m.script.sign(first, genesis(first))); err != nil {
			rt.Fatalf("genesis rejected: %v", err)
		}
		rt.Repeat(map[string]func(*rapid.T){
			"add": func(rt *rapid.T) {
				m.guardActive(rt)
				m.add(rt)
			},
			"add_with_foreign_co_sig": func(rt *rapid.T) {
				m.guardActive(rt)
				m.addWithForeignCoSig(rt)
			},
			"revoke": func(rt *rapid.T) {
				m.guardActive(rt)
				m.revoke(rt)
			},
			"revoked_cannot_sign": m.revokedDeviceCannotSign,
			"":                    m.check,
		})
	})
}

func (m *chainMachine) addWithForeignCoSig(rt *rapid.T) {
	signer, fresh, other := m.pick(rt, "signer"), m.newDevice(), m.pick(rt, "cosigner")
	forged := addDeviceCoSig(fresh, func(s *script) []byte { return chain.CoSign(s.accountID(), other.key) })
	err := m.state.Append(m.script.sign(signer, forged))
	var v *chain.Violation
	if !errors.As(err, &v) || v.Rule != chain.RuleCoSig {
		rt.Fatalf("co_sig by another device: got %v, want %s", err, chain.RuleCoSig)
	}
}

func (m *chainMachine) guardActive(rt *rapid.T) {
	if len(m.active) == 0 {
		rt.Skip()
	}
}
