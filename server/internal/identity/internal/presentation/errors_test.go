package presentation

import (
	"errors"
	"testing"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestEveryChainRuleKeepsItsReasonOnTheWire(t *testing.T) {
	t.Parallel()
	moved := map[chain.Rule]string{
		chain.RuleSeq: "chain_head_moved", chain.RulePrev: "chain_head_moved",
		chain.RuleClosed: "account_closed", chain.RuleEmpty: "account_closed",
	}
	for _, rule := range chain.Rules {
		want, ok := moved[rule]
		if !ok {
			want = string(rule)
		}
		err := violationError(&chain.Violation{Rule: rule}, errors.New("cause"))
		if got := platformtest.ErrorInfo(err).GetReason(); got != want {
			t.Errorf("rule %s: reason %q, want %q", rule, got, want)
		}
	}
}

func TestAnUnknownChainRuleIsAnInternalErrorWithoutAReason(t *testing.T) {
	t.Parallel()
	err := violationError(&chain.Violation{Rule: "no_such_rule"}, errors.New("cause"))
	if connect.CodeOf(err) != connect.CodeInternal || platformtest.ErrorInfo(err) != nil {
		t.Fatalf("got %v", err)
	}
}
