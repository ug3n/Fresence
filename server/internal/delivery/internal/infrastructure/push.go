package infrastructure

import (
	"context"
	"time"

	"github.com/jackc/pgx/v5/pgtype"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/db"
)

func timestamp(t time.Time) pgtype.Timestamptz { return pgtype.Timestamptz{Time: t, Valid: true} }

func (s *Store) SetPushTarget(ctx context.Context, target application.PushTarget, now time.Time) error {
	q := s.q(ctx)
	if err := q.ForgetPushTokenOfOthers(ctx, db.ForgetPushTokenOfOthersParams{Token: target.Token, DeviceID: target.Device}); err != nil {
		return wrap("forget push token of other devices", err)
	}
	return wrap("upsert push target", q.UpsertPushTarget(ctx, db.UpsertPushTargetParams{
		DeviceID: target.Device, AccountID: target.Account, Provider: target.Provider, Token: target.Token, Now: timestamp(now),
	}))
}

func (s *Store) ForgetPushToken(ctx context.Context, device []byte) error {
	return wrap("forget push token", s.q(ctx).ForgetPushToken(ctx, device))
}

func (s *Store) DeletePushTarget(ctx context.Context, device []byte) error {
	return wrap("delete push target", s.q(ctx).DeletePushTarget(ctx, device))
}

func (s *Store) DeleteAccountPushTargets(ctx context.Context, account []byte) error {
	return wrap("delete account push targets", s.q(ctx).DeleteAccountPushTargets(ctx, account))
}

func (s *Store) ForgetPushTokenIf(ctx context.Context, device []byte, token string) error {
	return wrap("forget gone push token", s.q(ctx).ForgetPushTokenIf(ctx, db.ForgetPushTokenIfParams{DeviceID: device, Token: token}))
}

func (s *Store) PushDevices(ctx context.Context, accounts [][]byte) ([]application.PushDevice, error) {
	rows, err := s.q(ctx).ListPushDevices(ctx, accounts)
	if err != nil {
		return nil, wrap("list push devices", err)
	}
	out := make([]application.PushDevice, len(rows))
	for i, r := range rows {
		out[i] = application.PushDevice{Account: r.AccountID, Device: r.DeviceID}
	}
	return out, nil
}

func (s *Store) ClaimPushes(ctx context.Context, devices [][]byte, now time.Time) ([]application.ClaimedPush, error) {
	rows, err := s.q(ctx).ClaimPushes(ctx, db.ClaimPushesParams{Column1: timestamp(now), Column2: devices})
	if err != nil {
		return nil, wrap("claim pushes", err)
	}
	out := make([]application.ClaimedPush, len(rows))
	for i, r := range rows {
		out[i] = application.ClaimedPush{Device: r.DeviceID, Token: r.Token}
	}
	return out, nil
}
