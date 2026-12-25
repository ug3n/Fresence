package infrastructure

import (
	"context"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/stats/internal/application"
	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
	"github.com/ug3n/Fresence/server/internal/stats/internal/infrastructure/db"
)

const rollupLockKey = 7_310_003

var cohortOffsets = []int32{1, 7, 30}

// Store keeps the stats schema in Postgres; its queries join the transaction of ctx.
type Store struct {
	pool *pgxpool.Pool
}

func NewStore(pool *pgxpool.Pool) *Store {
	return &Store{pool: pool}
}

func (s *Store) q(ctx context.Context) *db.Queries {
	return db.New(platform.Querier(ctx, s.pool))
}

func date(t time.Time) pgtype.Date {
	return pgtype.Date{Time: t, Valid: true}
}

func (s *Store) AddActivity(ctx context.Context, account []byte, day time.Time, kind domain.Kind) error {
	err := s.q(ctx).AddActivity(ctx, db.AddActivityParams{AccountID: account, Day: date(day), Kind: string(kind)})
	if err != nil {
		return fmt.Errorf("insert activity: %w", err)
	}
	return nil
}

func (s *Store) DeleteActivityOf(ctx context.Context, account []byte, at time.Time) error {
	q := s.q(ctx)
	if err := q.LockRollup(ctx, rollupLockKey); err != nil {
		return fmt.Errorf("lock rollup: %w", err)
	}
	if err := q.MarkErased(ctx, db.MarkErasedParams{AccountID: account, ErasedAt: pgtype.Timestamptz{Time: at, Valid: true}}); err != nil {
		return fmt.Errorf("mark erased: %w", err)
	}
	if err := q.FinalizeDaysOf(ctx, account); err != nil {
		return fmt.Errorf("finalize days: %w", err)
	}
	if err := q.FinalizeCohortsOf(ctx, account); err != nil {
		return fmt.Errorf("finalize cohorts: %w", err)
	}
	if err := q.DeleteActivationOf(ctx, account); err != nil {
		return fmt.Errorf("delete activation: %w", err)
	}
	if err := q.DeleteActivityOf(ctx, account); err != nil {
		return fmt.Errorf("delete activity: %w", err)
	}
	return nil
}

func (s *Store) TryRollupLock(ctx context.Context) (bool, error) {
	locked, err := s.q(ctx).TryRollupLock(ctx, rollupLockKey)
	if err != nil {
		return false, fmt.Errorf("try advisory lock: %w", err)
	}
	return locked, nil
}

func (s *Store) FirstActivityDay(ctx context.Context) (time.Time, bool, error) {
	first, err := s.q(ctx).FirstActivityDay(ctx)
	if err != nil {
		return time.Time{}, false, fmt.Errorf("read first day: %w", err)
	}
	return domain.DayOf(first.Time), first.Valid, nil
}

func (s *Store) ComputedDays(ctx context.Context, from, to time.Time) (map[time.Time]struct{}, error) {
	days, err := s.q(ctx).ComputedDays(ctx, db.ComputedDaysParams{FromDay: date(from), ToDay: date(to)})
	if err != nil {
		return nil, fmt.Errorf("read computed days: %w", err)
	}
	out := make(map[time.Time]struct{}, len(days))
	for _, d := range days {
		out[domain.DayOf(d.Time)] = struct{}{}
	}
	return out, nil
}

func (s *Store) WriteDay(ctx context.Context, day time.Time, totals application.Totals, computedAt time.Time) error {
	q := s.q(ctx)
	err := q.UpsertDay(ctx, db.UpsertDayParams{
		Column1: date(day), Column2: totals.Accounts, Column3: totals.Rooms, Column4: totals.MediaBytes,
		Column5: pgtype.Timestamptz{Time: computedAt, Valid: true},
	})
	if err != nil {
		return fmt.Errorf("upsert day: %w", err)
	}
	if err := q.UpsertCohorts(ctx, db.UpsertCohortsParams{Column1: date(day), Column2: cohortOffsets}); err != nil {
		return fmt.Errorf("upsert cohorts: %w", err)
	}
	return nil
}

func (s *Store) PruneErased(ctx context.Context, before time.Time) error {
	if _, err := s.q(ctx).PruneErased(ctx, pgtype.Timestamptz{Time: before, Valid: true}); err != nil {
		return fmt.Errorf("prune erased: %w", err)
	}
	return nil
}

func (s *Store) PruneActivity(ctx context.Context, before time.Time) error {
	if _, err := s.q(ctx).PruneActivity(ctx, date(before)); err != nil {
		return fmt.Errorf("prune: %w", err)
	}
	return nil
}
