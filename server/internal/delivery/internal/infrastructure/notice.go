package infrastructure

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgtype"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/db"
)

func (s *Store) Notice(ctx context.Context) (application.Notice, error) {
	r, err := s.q(ctx).GetNotice(ctx)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Notice{}, nil
	}
	if err != nil {
		return application.Notice{}, wrap("get notice", err)
	}
	return application.Notice{ID: r.ID, Text: r.Body, SentAt: r.SentAt.Time, EndsAt: r.EndsAt.Time}, nil
}

func (s *Store) PutNotice(ctx context.Context, n application.Notice) error {
	return wrap("put notice", s.q(ctx).PutNotice(ctx, db.PutNoticeParams{
		ID:     n.ID,
		Body:   n.Text,
		SentAt: pgtype.Timestamptz{Time: n.SentAt, Valid: true},
		EndsAt: pgtype.Timestamptz{Time: n.EndsAt, Valid: true},
	}))
}

func (s *Store) DeleteNotice(ctx context.Context) error {
	return wrap("delete notice", s.q(ctx).DeleteNotice(ctx))
}
