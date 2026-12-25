package application

import (
	"bytes"
	"context"
	"errors"
	"fmt"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const packTotalMax = 512 << 20

// PackTuning changes the caps of packs in tests.
type PackTuning struct {
	// Total caps the bytes of the packs of all accounts; zero keeps 512 MiB.
	Total int64
}

// Packs stores the ciphertext of shared card packs; the server never sees the key.
type Packs struct {
	store   PackStore
	devices platform.SessionDevices
	tx      platform.TxManager
	clock   platform.Clock
	tiers   *platform.TierGate
	total   int64
}

func NewPacks(store PackStore, devices platform.SessionDevices, tx platform.TxManager, clock platform.Clock, tiers *platform.TierGate, tuning PackTuning) *Packs {
	total := tuning.Total
	if total == 0 {
		total = packTotalMax
	}
	return &Packs{store: store, devices: devices, tx: tx, clock: clock, tiers: tiers, total: total}
}

// Uploader is the session a pack is stored by.
type Uploader struct {
	Account []byte
	Device  []byte
}

// Put stores a pack for its owner. The same bytes under a taken id succeed without a change of owner or
// quota; other bytes are ErrPackTaken.
func (p *Packs) Put(ctx context.Context, by Uploader, id, ciphertext []byte) error {
	if err := domain.CheckPack(id, ciphertext); err != nil {
		return fmt.Errorf("put pack: %w", err)
	}
	owner := by.Account
	limits, tier := p.tiers.Limits(ctx, owner)
	err := p.tx.InTx(ctx, func(ctx context.Context) error {
		if err := platform.CheckSession(ctx, p.devices, by.Account, by.Device); err != nil {
			return fmt.Errorf("uploader: %w", err)
		}
		if err := p.store.LockOwnerPacks(ctx, owner); err != nil {
			return fmt.Errorf("lock packs: %w", err)
		}
		existing, err := p.store.Pack(ctx, id)
		switch {
		case err == nil:
			return sameBytes(existing, ciphertext)
		case !errors.Is(err, ErrPackNotFound):
			return fmt.Errorf("find pack: %w", err)
		}
		stored, err := p.store.CountPacks(ctx, owner)
		if err != nil {
			return fmt.Errorf("count packs: %w", err)
		}
		if err := domain.CheckPackQuota(stored, limits.MaxPacks); err != nil {
			return p.tiers.Exceeded(tier, platform.LimitPacks, fmt.Errorf("count packs: %w", err))
		}
		inserted, err := p.store.InsertPack(ctx, id, owner, ciphertext, p.clock.Now())
		if err != nil {
			return fmt.Errorf("insert pack: %w", err)
		}
		if inserted {
			return p.withinShare(ctx, owner, int64(len(ciphertext)), limits.MaxPacks)
		}
		raced, err := p.store.Pack(ctx, id)
		if err != nil {
			return fmt.Errorf("find raced pack: %w", err)
		}
		return sameBytes(raced, ciphertext)
	})
	if err != nil {
		return fmt.Errorf("put pack: %w", err)
	}
	return nil
}

// The usage is read after the insert: the insert locks the counter of all accounts until commit, so puts running
// at once cannot pass the share together.
func (p *Packs) withinShare(ctx context.Context, owner []byte, added int64, maxPacks int) error {
	usage, err := p.store.PackUsage(ctx, owner)
	if err != nil {
		return fmt.Errorf("pack usage: %w", err)
	}
	limit := int64(maxPacks) * domain.MaxPackBytes
	if usage.AccountBytes > platform.FairShare(limit, p.total, usage.TotalBytes-added) {
		return domain.ErrPackQuota
	}
	return nil
}

func sameBytes(existing Pack, ciphertext []byte) error {
	if bytes.Equal(existing.Ciphertext, ciphertext) {
		return nil
	}
	return ErrPackTaken
}

func (p *Packs) Get(ctx context.Context, id []byte) ([]byte, error) {
	if err := domain.CheckPackID(id); err != nil {
		return nil, fmt.Errorf("get pack: %w", err)
	}
	pack, err := p.store.Pack(ctx, id)
	if err != nil {
		return nil, fmt.Errorf("get pack: %w", err)
	}
	return pack.Ciphertext, nil
}

// OwnerGone deletes the packs of a closed or erased account, under the lock Put takes, so a store that
// started before the account went away is not left behind.
func (p *Packs) OwnerGone(ctx context.Context, owner []byte) error {
	err := p.tx.InTx(ctx, func(ctx context.Context) error {
		if err := p.store.LockOwnerPacks(ctx, owner); err != nil {
			return fmt.Errorf("lock packs: %w", err)
		}
		if _, err := p.store.DeletePacks(ctx, owner); err != nil {
			return fmt.Errorf("delete packs: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("delete packs of a gone account: %w", err)
	}
	return nil
}
