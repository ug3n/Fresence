package platform

import (
	"context"
	"errors"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
)

// Names of the limits an unlinked account can be refused, as clients read them from the error metadata.
const (
	LimitMediaUpload = "media_upload"
	LimitRooms       = "rooms"
	LimitPacks       = "packs"
	LimitRoomLog     = "room_log"
)

const (
	metadataLimit = "limit"
)

var errNoTierSource = errors.New("FRESENCE_ENFORCE_TIERS: no context provides platform.AccountTier")

// UnlinkedError is the refusal of an action the unlinked tier does not have. A presentation layer returns
// Connect() for it.
type UnlinkedError struct {
	Limit string
}

func (e UnlinkedError) Error() string {
	return "account is unlinked: " + e.Limit
}

// Connect is PermissionDenied with reason account_unlinked and the limit's name under metadata "limit".
func (e UnlinkedError) Connect() *connect.Error {
	return ErrorWithReason(connect.CodePermissionDenied, "join a room with another account to unlock this", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_UNLINKED,
		map[string]string{metadataLimit: e.Limit}).WithCause(e)
}

// TierGate is what a context asks for the limits of an account. With FRESENCE_ENFORCE_TIERS off every
// account has the linked limits and no tier lookup happens.
type TierGate struct {
	tier    AccountTier
	limits  TierLimits
	enforce bool
	refused *prometheus.CounterVec
}

// NewTierGate fails when tiers are enforced and no context provides AccountTier.
func NewTierGate(cfg Config, tier AccountTier, registry *prometheus.Registry) (*TierGate, error) {
	if cfg.EnforceTiers && tier == nil {
		return nil, errNoTierSource
	}
	limits := DefaultTierLimits
	if cfg.MediaAccountQuota > 0 {
		limits.Linked.MediaAccountQuota = cfg.MediaAccountQuota
	}
	refused := prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "fresence_tier_refused_total", Help: "Actions refused to an unlinked account, by limit.",
	}, []string{"limit"})
	for _, limit := range []string{LimitMediaUpload, LimitRooms, LimitPacks, LimitRoomLog} {
		refused.WithLabelValues(limit)
	}
	registry.MustRegister(refused)
	return &TierGate{tier: tier, limits: limits, enforce: cfg.EnforceTiers, refused: refused}, nil
}

// Limits returns the tier of account and the limits of that tier; the tier is linked when tiers are not
// enforced.
func (g *TierGate) Limits(ctx context.Context, account []byte) (Limits, Tier) {
	tier := TierLinked
	if g.enforce {
		tier = g.tier.Of(ctx, account)
	}
	return g.limits.For(tier), tier
}

// Linked returns the limits of a linked account, for an action counted against them whoever takes it, such
// as joining a room.
func (g *TierGate) Linked() Limits { return g.limits.Linked }

// Refuse counts a refusal of limit and returns the error to hand to the client.
func (g *TierGate) Refuse(limit string) UnlinkedError {
	g.refused.WithLabelValues(limit).Inc()
	return UnlinkedError{Limit: limit}
}

// Exceeded is the error for a count or size limit that was hit: the unlinked refusal when the account is
// unlinked, linkedErr when the limit is one a linked account has too.
func (g *TierGate) Exceeded(tier Tier, limit string, linkedErr error) error {
	if tier == TierLinked {
		return linkedErr
	}
	return g.Refuse(limit)
}
