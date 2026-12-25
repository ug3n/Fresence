package infrastructure

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/db"
)

func (s *Store) MarkLinked(ctx context.Context, accounts [][]byte, now time.Time) (int64, error) {
	n, err := s.q(ctx).MarkLinked(ctx, db.MarkLinkedParams{Now: ts(now), Ids: accounts})
	return n, wrap("mark linked", err)
}

func (s *Store) AccountLinked(ctx context.Context, id []byte) (bool, error) {
	linked, err := s.q(ctx).AccountLinked(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return false, nil
	}
	return linked, wrap("account linked", err)
}
