package platform_test

import (
	"context"
	"errors"
	"testing"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type fixedTier platform.Tier

func (f fixedTier) Of(context.Context, []byte) platform.Tier { return platform.Tier(f) }

func TestTierGateGivesEveryoneLinkedLimitsWhenNotEnforced(t *testing.T) {
	t.Parallel()
	gate, err := platform.NewTierGate(platform.Config{}, fixedTier(platform.TierUnlinked), prometheus.NewRegistry())
	if err != nil {
		t.Fatal(err)
	}

	limits, tier := gate.Limits(t.Context(), []byte("a"))

	if tier != platform.TierLinked || limits != platform.DefaultTierLimits.Linked {
		t.Fatalf("got tier %v limits %+v, want the linked ones", tier, limits)
	}
}

func TestTierGateAppliesTheTierWhenEnforced(t *testing.T) {
	t.Parallel()
	for tier, want := range map[platform.Tier]platform.Limits{
		platform.TierUnlinked: platform.DefaultTierLimits.Unlinked,
		platform.TierLinked:   platform.DefaultTierLimits.Linked,
	} {
		gate, err := platform.NewTierGate(platform.Config{EnforceTiers: true}, fixedTier(tier), prometheus.NewRegistry())
		if err != nil {
			t.Fatal(err)
		}
		if got, gotTier := gate.Limits(t.Context(), []byte("a")); got != want || gotTier != tier {
			t.Errorf("tier %v: got %v and %+v, want %+v", tier, gotTier, got, want)
		}
	}
}

func TestTierGateTakesTheMediaQuotaOverrideForLinkedAccounts(t *testing.T) {
	t.Parallel()
	gate, err := platform.NewTierGate(platform.Config{EnforceTiers: true, MediaAccountQuota: 16 << 20}, fixedTier(platform.TierLinked), prometheus.NewRegistry())
	if err != nil {
		t.Fatal(err)
	}
	if limits, _ := gate.Limits(t.Context(), []byte("a")); limits.MediaAccountQuota != 16<<20 {
		t.Fatalf("media quota %d, want 16 MiB", limits.MediaAccountQuota)
	}
}

func TestEnforcingTiersWithoutATierSourceFailsAtStart(t *testing.T) {
	t.Parallel()
	if _, err := platform.NewTierGate(platform.Config{EnforceTiers: true}, nil, prometheus.NewRegistry()); err == nil {
		t.Fatal("tiers enforced with nobody to tell the tier must not start")
	}
	if _, err := platform.NewTierGate(platform.Config{}, nil, prometheus.NewRegistry()); err != nil {
		t.Fatalf("no tier source with the switch off: %v", err)
	}
}

func TestRefusalIsPermissionDeniedWithTheLimitAndCountsByLimit(t *testing.T) {
	t.Parallel()
	registry := prometheus.NewRegistry()
	gate, err := platform.NewTierGate(platform.Config{}, nil, registry)
	if err != nil {
		t.Fatal(err)
	}

	refusal := gate.Refuse(platform.LimitPacks)
	var unlinked platform.UnlinkedError
	if !errors.As(refusal, &unlinked) {
		t.Fatalf("got %v, want an UnlinkedError", refusal)
	}
	err = unlinked.Connect()

	platformtest.Expect(t, err, connect.CodePermissionDenied, "account_unlinked")
	if got := platformtest.ErrorInfo(err).GetMetadata()["limit"]; got != platform.LimitPacks {
		t.Fatalf("metadata limit %q, want %q", got, platform.LimitPacks)
	}
	if n, _ := platformtest.Sample(t, registry, "fresence_tier_refused_total", map[string]string{"limit": platform.LimitPacks}); n != 1 {
		t.Fatalf("packs counter %v, want 1", n)
	}
	if n, ok := platformtest.Sample(t, registry, "fresence_tier_refused_total", map[string]string{"limit": platform.LimitRooms}); !ok || n != 0 {
		t.Fatalf("rooms counter %v (present %v), want a zero series", n, ok)
	}
}

func TestExceededIsTheLinkedErrorForALinkedAccountAndTheRefusalForAnUnlinkedOne(t *testing.T) {
	t.Parallel()
	gate, err := platform.NewTierGate(platform.Config{}, nil, prometheus.NewRegistry())
	if err != nil {
		t.Fatal(err)
	}
	linkedErr := errors.New("the ordinary quota")

	if got := gate.Exceeded(platform.TierLinked, platform.LimitRooms, linkedErr); !errors.Is(got, linkedErr) {
		t.Fatalf("linked: got %v", got)
	}
	var unlinked platform.UnlinkedError
	if got := gate.Exceeded(platform.TierUnlinked, platform.LimitRooms, linkedErr); !errors.As(got, &unlinked) || unlinked.Limit != platform.LimitRooms {
		t.Fatalf("unlinked: got %v", got)
	}
}
