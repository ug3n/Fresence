package application

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
)

const (
	rollupInterval = time.Hour
	retentionDays  = 400
	recomputeDays  = 3
	// erasedKeepDays outlasts any redelivery of an event queued before the erasure.
	erasedKeepDays = 30
)

type Totals struct {
	Accounts   int64
	Rooms      int64
	MediaBytes int64
}

type Accounts interface {
	Accounts(ctx context.Context) (int64, error)
}

type Rooms interface {
	CountRooms(ctx context.Context) (int64, error)
	RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error)
	IsAccountGroup(group, account []byte) bool
}

type Media interface {
	TotalStoredBytes(ctx context.Context) (int64, error)
}

type RollupStore interface {
	// TryRollupLock takes the rollup lock until the transaction of ctx ends; false when another replica holds it.
	TryRollupLock(ctx context.Context) (bool, error)
	FirstActivityDay(ctx context.Context) (day time.Time, found bool, err error)
	ComputedDays(ctx context.Context, from, to time.Time) (map[time.Time]struct{}, error)
	// WriteDay computes the day from the raw activity and its cohorts; the totals are stored only for a new day.
	WriteDay(ctx context.Context, day time.Time, totals Totals, computedAt time.Time) error
	PruneActivity(ctx context.Context, before time.Time) error
	PruneErased(ctx context.Context, before time.Time) error
}

// Rollup turns raw activity into daily stats. Every replica runs it hourly; the advisory lock lets one of
// them compute and the primary key of the day keeps a second run from adding a row.
type Rollup struct {
	store    RollupStore
	tx       platform.TxManager
	clock    platform.Clock
	accounts Accounts
	rooms    Rooms
	media    Media
	log      *slog.Logger

	cancel context.CancelFunc
	done   sync.WaitGroup
}

func NewRollup(store RollupStore, tx platform.TxManager, clock platform.Clock, accounts Accounts, rooms Rooms, media Media, log *slog.Logger) *Rollup {
	return &Rollup{store: store, tx: tx, clock: clock, accounts: accounts, rooms: rooms, media: media, log: log}
}

// Run computes every finished day without a row and the last days again, then prunes old activity and erasure marks.
func (r *Rollup) Run(ctx context.Context) error {
	now := r.clock.Now()
	today := domain.DayOf(now)
	totals, err := r.totals(ctx)
	if err != nil {
		return err
	}
	err = r.tx.InTx(ctx, func(ctx context.Context) error {
		locked, err := r.store.TryRollupLock(ctx)
		if err != nil {
			return fmt.Errorf("rollup lock: %w", err)
		}
		if !locked {
			return nil
		}
		if err := r.computeUntil(ctx, today.AddDate(0, 0, -1), totals, now); err != nil {
			return err
		}
		if err := r.store.PruneActivity(ctx, today.AddDate(0, 0, -retentionDays)); err != nil {
			return fmt.Errorf("prune activity: %w", err)
		}
		if err := r.store.PruneErased(ctx, now.AddDate(0, 0, -erasedKeepDays)); err != nil {
			return fmt.Errorf("prune erased: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("stats rollup: %w", err)
	}
	return nil
}

func (r *Rollup) computeUntil(ctx context.Context, last time.Time, totals Totals, now time.Time) error {
	first, found, err := r.store.FirstActivityDay(ctx)
	if err != nil {
		return fmt.Errorf("first activity day: %w", err)
	}
	if !found || last.Before(first) {
		return nil
	}
	computed, err := r.store.ComputedDays(ctx, first, last)
	if err != nil {
		return fmt.Errorf("computed days: %w", err)
	}
	recomputeFrom := last.AddDate(0, 0, 1-recomputeDays)
	for day := first; !day.After(last); day = day.AddDate(0, 0, 1) {
		if _, done := computed[day]; done && day.Before(recomputeFrom) {
			continue
		}
		if err := r.store.WriteDay(ctx, day, totals, now); err != nil {
			return fmt.Errorf("write day %s: %w", day.Format(time.DateOnly), err)
		}
	}
	return nil
}

func (r *Rollup) totals(ctx context.Context) (Totals, error) {
	var t Totals
	var err error
	if t.Accounts, err = r.accounts.Accounts(ctx); err != nil {
		return Totals{}, fmt.Errorf("count accounts: %w", err)
	}
	if t.Rooms, err = r.rooms.CountRooms(ctx); err != nil {
		return Totals{}, fmt.Errorf("count rooms: %w", err)
	}
	if t.MediaBytes, err = r.media.TotalStoredBytes(ctx); err != nil {
		return Totals{}, fmt.Errorf("count media bytes: %w", err)
	}
	return t, nil
}

func (r *Rollup) Start(ctx context.Context) error {
	ctx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	r.cancel = cancel
	r.done.Go(func() {
		ticker := time.NewTicker(rollupInterval)
		defer ticker.Stop()
		for {
			if err := r.Run(ctx); err != nil && !errors.Is(err, context.Canceled) {
				r.log.WarnContext(ctx, "stats_rollup_failed", "error", err.Error())
			}
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			}
		}
	})
	return nil
}

func (r *Rollup) Stop(context.Context) error {
	r.cancel()
	r.done.Wait()
	return nil
}
