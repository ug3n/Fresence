package application

import (
	"context"
	"fmt"
	"log/slog"
	"sync"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const maxCachedTiers = 50_000

// Rooms is what linking needs from the rooms context: the live members of a room as it is now.
type Rooms interface {
	Members(ctx context.Context, room []byte) ([][]byte, error)
}

// Linking marks accounts linked once they share a room. linked_at is written once and never cleared, so
// leaving or being kicked does not change a tier, and a redelivered event changes nothing.
type Linking struct {
	store TierStore
	rooms Rooms
	clock platform.Clock
}

// NewLinking returns a Linking that does nothing when rooms is nil, for an app without the rooms context.
func NewLinking(store Store, rooms Rooms, clock platform.Clock) *Linking {
	return &Linking{store: store, rooms: rooms, clock: clock}
}

// RoomJoined links every member of the room when it has two or more.
func (l *Linking) RoomJoined(ctx context.Context, room []byte) error {
	if l.rooms == nil {
		return nil
	}
	members, err := l.rooms.Members(ctx, room)
	if err != nil {
		return fmt.Errorf("list room members: %w", err)
	}
	if len(members) < 2 {
		return nil
	}
	if _, err := l.store.MarkLinked(ctx, members, l.clock.Now()); err != nil {
		return fmt.Errorf("mark members linked: %w", err)
	}
	return nil
}

// Tiers answers platform.AccountTier from linked_at. Only a linked answer is cached: the mark is never cleared,
// while an unlinked answer flips on a join that any replica may handle.
type Tiers struct {
	store TierStore
	log   *slog.Logger

	mu     sync.Mutex
	linked map[string]struct{}
}

func NewTiers(store Store, log *slog.Logger) *Tiers {
	return &Tiers{store: store, log: log, linked: map[string]struct{}{}}
}

// Of is unlinked for an unknown account and when the store fails.
func (t *Tiers) Of(ctx context.Context, account []byte) platform.Tier {
	if t.cachedLinked(string(account)) {
		return platform.TierLinked
	}
	linked, err := t.store.AccountLinked(ctx, account)
	if err != nil {
		t.log.WarnContext(ctx, "identity_tier_failed", "error", err.Error())
		return platform.TierUnlinked
	}
	if !linked {
		return platform.TierUnlinked
	}
	t.rememberLinked(string(account))
	return platform.TierLinked
}

func (t *Tiers) cachedLinked(account string) bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	_, ok := t.linked[account]
	return ok
}

func (t *Tiers) rememberLinked(account string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if len(t.linked) >= maxCachedTiers {
		clear(t.linked)
	}
	t.linked[account] = struct{}{}
}
