package platform

import (
	"context"
)

// Tier is the budget class of an account. The zero value is the restrictive one.
type Tier int

const (
	// TierUnlinked is an account that never shared a room with another account.
	TierUnlinked Tier = iota
	// TierLinked is an account that was once a member of a room with another member; it never goes back.
	TierLinked
)

// AccountTier tells which budget an account has; identity implements it and other contexts consume it.
// An unknown account is unlinked.
type AccountTier interface {
	Of(ctx context.Context, account []byte) Tier
}

// Limits are the per-account limits that differ between tiers. A zero count or byte limit refuses the
// action outright.
type Limits struct {
	// MediaAccountQuota is the bytes an account may hold in media, stored plus reserved.
	MediaAccountQuota int64
	// MaxOpenUploads is the media uploads an account may have open at once.
	MaxOpenUploads int
	// MaxRooms is the rooms an account may be a member of.
	MaxRooms int
	// MaxSoloLogEvents is the events a room log may hold while the room has one member; a room with two or
	// more members is not bound by it.
	MaxSoloLogEvents int
	// MaxLogBytes is the bytes the logs of all rooms an account created may hold together.
	MaxLogBytes int64
	// MaxPacks is the packs an account may own.
	MaxPacks int
}

// TierLimits holds the limits of each tier. Linked is what the server enforced before tiers existed. Contexts
// read it through TierGate and keep no copy of the numbers.
type TierLimits struct {
	Linked, Unlinked Limits
}

// For returns the limits of tier.
func (t TierLimits) For(tier Tier) Limits {
	if tier == TierLinked {
		return t.Linked
	}
	return t.Unlinked
}

// DefaultTierLimits is the table the server runs with.
var DefaultTierLimits = TierLimits{
	Linked: Limits{
		MediaAccountQuota: 100 << 20,
		MaxOpenUploads:    4,
		MaxRooms:          50,
		MaxSoloLogEvents:  10_000,
		MaxLogBytes:       256 << 20,
		MaxPacks:          200,
	},
	Unlinked: Limits{
		MaxRooms:         3,
		MaxSoloLogEvents: 64,
		MaxLogBytes:      64 << 20,
		MaxPacks:         3,
	},
}
