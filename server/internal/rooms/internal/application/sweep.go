package application

import (
	"context"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

const sweepInterval = time.Hour

// Sweep expires log entries, Welcomes, join requests and refusals by age and invites by date; the group records stay.
func (r *Rooms) Sweep(ctx context.Context) error {
	now := r.clock.Now()
	cutoff := now.Add(-domain.LogRetention)
	for _, e := range []struct {
		before time.Time
		expire expiry
	}{
		{cutoff, r.store.ExpireLog},
		{cutoff, r.store.ExpireWelcomes},
		{cutoff, r.store.ExpireRequests},
		{cutoff, r.store.ExpireRefusals},
		{now, r.store.ExpireInvites},
	} {
		if err := expireInChunks(ctx, e.before, e.expire); err != nil {
			return fmt.Errorf("sweep: %w", err)
		}
	}
	return nil
}

type expiry func(ctx context.Context, before time.Time, chunk int32) (int64, error)

// expireInChunks runs outside a transaction, so every chunk commits alone and drops its locks.
func expireInChunks(ctx context.Context, before time.Time, expire expiry) error {
	for {
		n, err := expire(ctx, before, domain.SweepChunk)
		if err != nil || n < domain.SweepChunk {
			return err
		}
	}
}

func (r *Rooms) Start(ctx context.Context) error {
	ctx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	r.cancel = cancel
	r.done.Go(func() {
		ticker := time.NewTicker(sweepInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				if err := r.Sweep(ctx); err != nil && ctx.Err() == nil {
					r.log.WarnContext(ctx, "rooms_sweep_failed", "error", err.Error())
				}
			}
		}
	})
	return nil
}

func (r *Rooms) Stop(context.Context) error {
	r.cancel()
	r.done.Wait()
	return nil
}
