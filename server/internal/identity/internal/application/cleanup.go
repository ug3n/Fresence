package application

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	cleanupInterval = nonceLifetime
	// A delete holds the counter row of all KeyPackages until it commits.
	keyPackageChunk = 500
)

// Cleanup deletes expired nonces, sessions, KeyPackages and provisioning messages and registrations older than the limit window.
type Cleanup struct {
	store  Store
	clock  platform.Clock
	log    *slog.Logger
	cancel context.CancelFunc
	done   sync.WaitGroup
}

func NewCleanup(store Store, clock platform.Clock, log *slog.Logger) *Cleanup {
	return &Cleanup{store: store, clock: clock, log: log}
}

func (c *Cleanup) Once(ctx context.Context) error {
	now := c.clock.Now()
	var failed []error
	if _, _, err := c.store.DeleteExpired(ctx, now); err != nil {
		failed = append(failed, fmt.Errorf("delete expired nonces and sessions: %w", err))
	}
	if _, err := c.store.DeleteRegistrationsBefore(ctx, now.Add(-registrationWindow)); err != nil {
		failed = append(failed, fmt.Errorf("delete old registrations: %w", err))
	}
	if err := c.deleteKeyPackagesBefore(ctx, now.Add(-keyPackageLifetime)); err != nil {
		failed = append(failed, err)
	}
	if _, err := c.store.DeleteExpiredProvision(ctx, now); err != nil {
		failed = append(failed, fmt.Errorf("delete expired provisioning messages: %w", err))
	}
	return errors.Join(failed...)
}

func (c *Cleanup) deleteKeyPackagesBefore(ctx context.Context, before time.Time) error {
	for {
		n, err := c.store.DeleteKeyPackagesBefore(ctx, before, keyPackageChunk)
		if err != nil {
			return fmt.Errorf("delete expired key packages: %w", err)
		}
		if n < keyPackageChunk {
			return nil
		}
	}
}

func (c *Cleanup) Start(ctx context.Context) error {
	ctx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	c.cancel = cancel
	c.done.Go(func() {
		ticker := time.NewTicker(cleanupInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				if err := c.Once(ctx); err != nil && ctx.Err() == nil {
					c.log.WarnContext(ctx, "identity_cleanup_failed", "error", err.Error())
				}
			}
		}
	})
	return nil
}

func (c *Cleanup) Stop(context.Context) error {
	c.cancel()
	c.done.Wait()
	return nil
}
