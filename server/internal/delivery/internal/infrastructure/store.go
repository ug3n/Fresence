package infrastructure

import (
	"context"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/db"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Store keeps the delivery schema in Postgres; its queries join the transaction of ctx.
type Store struct {
	pool *pgxpool.Pool
}

func NewStore(pool *pgxpool.Pool) *Store {
	return &Store{pool: pool}
}

func (s *Store) q(ctx context.Context) *db.Queries {
	return db.New(platform.Querier(ctx, s.pool))
}

func wrap(what string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", what, err)
}

func (s *Store) TouchLastSeen(ctx context.Context, account []byte, at time.Time) error {
	return wrap("touch last seen", s.q(ctx).TouchLastSeen(ctx, db.TouchLastSeenParams{AccountID: account, SeenAt: pgtype.Timestamptz{Time: at, Valid: true}}))
}

func (s *Store) LastSeen(ctx context.Context, accounts [][]byte) (map[string]time.Time, error) {
	rows, err := s.q(ctx).ListLastSeen(ctx, accounts)
	if err != nil {
		return nil, wrap("list last seen", err)
	}
	out := make(map[string]time.Time, len(rows))
	for _, r := range rows {
		out[string(r.AccountID)] = r.SeenAt.Time
	}
	return out, nil
}

func (s *Store) DeleteLastSeen(ctx context.Context, account []byte) error {
	if err := s.q(ctx).DeleteAccountDeviceLastSeen(ctx, account); err != nil {
		return wrap("delete device last seen of the account", err)
	}
	return wrap("delete last seen", s.q(ctx).DeleteLastSeen(ctx, account))
}

func (s *Store) TouchDeviceLastSeen(ctx context.Context, account, device []byte, at time.Time) error {
	return wrap("touch device last seen", s.q(ctx).TouchDeviceLastSeen(ctx, db.TouchDeviceLastSeenParams{AccountID: account, DeviceID: device, SeenAt: pgtype.Timestamptz{Time: at, Valid: true}}))
}

func (s *Store) DevicesLastSeen(ctx context.Context, account []byte) (map[string]time.Time, error) {
	rows, err := s.q(ctx).ListDeviceLastSeen(ctx, account)
	if err != nil {
		return nil, wrap("list device last seen", err)
	}
	out := make(map[string]time.Time, len(rows))
	for _, r := range rows {
		out[string(r.DeviceID)] = r.SeenAt.Time
	}
	return out, nil
}

func (s *Store) DeleteDeviceLastSeen(ctx context.Context, account, device []byte) error {
	return wrap("delete device last seen", s.q(ctx).DeleteDeviceLastSeen(ctx, db.DeleteDeviceLastSeenParams{AccountID: account, DeviceID: device}))
}
