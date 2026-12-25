package infrastructure

import (
	"context"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func (s *Store) CountAccounts(ctx context.Context) (int64, error) {
	n, err := s.q(ctx).CountAccounts(ctx)
	return n, wrap("count accounts", err)
}

func (s *Store) CountActiveDevices(ctx context.Context, now time.Time) ([]platform.ClientCount, error) {
	rows, err := s.q(ctx).CountActiveDevicesByClient(ctx, ts(now))
	if err != nil {
		return nil, wrap("count active devices", err)
	}
	out := make([]platform.ClientCount, len(rows))
	for i, r := range rows {
		out[i] = platform.ClientCount{Platform: r.Platform, Version: r.AppVersion, Devices: r.Devices}
	}
	return out, nil
}
