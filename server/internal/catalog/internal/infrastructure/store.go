package infrastructure

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/infrastructure/db"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Store keeps the catalog schema in Postgres; its queries join the transaction of ctx.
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

func (s *Store) Pack(ctx context.Context, id []byte) (application.Pack, error) {
	row, err := s.q(ctx).GetPack(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Pack{}, application.ErrPackNotFound
	}
	if err != nil {
		return application.Pack{}, wrap("get pack", err)
	}
	return application.Pack{Owner: row.OwnerAccount, Ciphertext: row.Ciphertext}, nil
}

func (s *Store) InsertPack(ctx context.Context, id, owner, ciphertext []byte, now time.Time) (bool, error) {
	n, err := s.q(ctx).InsertPack(ctx, db.InsertPackParams{
		ID: id, OwnerAccount: owner, Ciphertext: ciphertext, CreatedAt: pgtype.Timestamptz{Time: now, Valid: true},
	})
	return n == 1, wrap("insert pack", err)
}

func (s *Store) PackUsage(ctx context.Context, owner []byte) (application.PackUsage, error) {
	row, err := s.q(ctx).PackUsage(ctx, owner)
	if err != nil {
		return application.PackUsage{}, wrap("pack usage", err)
	}
	return application.PackUsage{AccountBytes: row.AccountBytes, TotalBytes: row.TotalBytes}, nil
}

func (s *Store) CountPacks(ctx context.Context, owner []byte) (int64, error) {
	n, err := s.q(ctx).CountPacksOf(ctx, owner)
	return n, wrap("count packs", err)
}

func (s *Store) LockOwnerPacks(ctx context.Context, owner []byte) error {
	return wrap("lock packs", platform.LockXact(ctx, s.pool, "catalog", "packs", owner))
}

func (s *Store) DeletePacks(ctx context.Context, owner []byte) (int64, error) {
	n, err := s.q(ctx).DeletePacksOf(ctx, owner)
	return n, wrap("delete packs", err)
}
