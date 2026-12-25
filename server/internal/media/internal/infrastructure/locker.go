package infrastructure

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/tus/tusd/v2/pkg/handler"

	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure/db"
)

const (
	lockRetry    = 25 * time.Millisecond
	lockRetryMax = time.Second
	defaultLease = 30 * time.Second
	unlockLimit  = 10 * time.Second
	renewsPerTTL = 3
)

// Locker serializes requests to one upload across replicas with a lease row in media.upload_locks. A
// holder keeps no connection: it renews the lease every third of its lifetime and deletes the row on
// Unlock, and a lease of a crashed holder is taken over once it has expired. A waiter flags the row, and
// the holder passes that to tusd as a release request on its next renewal.
type Locker struct {
	pool *pgxpool.Pool
	log  *slog.Logger
	ttl  time.Duration
}

func NewLocker(pool *pgxpool.Pool, log *slog.Logger) *Locker {
	return &Locker{pool: pool, log: log, ttl: defaultLease}
}

// WithLease returns a locker whose leases live for ttl.
func (l *Locker) WithLease(ttl time.Duration) *Locker {
	c := *l
	c.ttl = ttl
	return &c
}

// NewLock is tusd's entry. The lock is keyed by the object id in front of the "+" of a tus upload id, so
// the janitor, which knows only that id, takes the same lease.
func (l *Locker) NewLock(id string) (handler.Lock, error) {
	name, _, _ := strings.Cut(id, "+")
	return l.lease(name), nil
}

// TryLock takes the lease of an upload at once or reports that someone holds it.
func (l *Locker) TryLock(ctx context.Context, id []byte) (func() error, bool, error) {
	k := l.lease(hex.EncodeToString(id))
	taken, err := k.take(ctx)
	if err != nil || !taken {
		return nil, false, err
	}
	k.heartbeat(ctx, func() {})
	return k.Unlock, true, nil
}

// Interrupt asks the holder of an upload's lease to let go: tusd cuts its request at the holder's next renewal.
func (l *Locker) Interrupt(ctx context.Context, id []byte) error {
	if err := db.New(l.pool).RequestUploadLeaseRelease(ctx, hex.EncodeToString(id)); err != nil {
		return fmt.Errorf("request lease release: %w", err)
	}
	return nil
}

// Purge forgets leases of holders that crashed long ago.
func (l *Locker) Purge(ctx context.Context) error {
	if err := db.New(l.pool).PurgeUploadLeases(ctx); err != nil {
		return fmt.Errorf("purge upload leases: %w", err)
	}
	return nil
}

func (l *Locker) lease(name string) *lease {
	return &lease{locker: l, name: name, holder: rand.Text()}
}

type lease struct {
	locker *Locker
	name   string
	holder string
	stop   context.CancelFunc
	done   chan struct{}
}

func (k *lease) take(ctx context.Context) (bool, error) {
	n, err := db.New(k.locker.pool).TakeUploadLease(ctx, db.TakeUploadLeaseParams{
		UploadID: k.name, Holder: k.holder, TtlSeconds: k.locker.ttl.Seconds(),
	})
	if err != nil {
		return false, fmt.Errorf("take upload lease: %w", err)
	}
	return n == 1, nil
}

func (k *lease) Lock(ctx context.Context, requestRelease func()) error {
	asked := false
	for wait := lockRetry; ; wait = min(2*wait, lockRetryMax) {
		taken, err := k.take(ctx)
		if ctx.Err() != nil {
			return handler.ErrFileLocked
		}
		if err != nil {
			return err
		}
		if taken {
			k.heartbeat(ctx, requestRelease)
			return nil
		}
		if !asked {
			if err := db.New(k.locker.pool).RequestUploadLeaseRelease(ctx, k.name); err != nil && ctx.Err() == nil {
				return fmt.Errorf("request lease release: %w", err)
			}
			asked = true
		}
		select {
		case <-ctx.Done():
			return handler.ErrFileLocked
		case <-time.After(wait):
		}
	}
}

func (k *lease) heartbeat(parent context.Context, requestRelease func()) {
	ctx, cancel := context.WithCancel(context.WithoutCancel(parent))
	k.stop = cancel
	k.done = make(chan struct{})
	go func() {
		defer close(k.done)
		ticker := time.NewTicker(k.locker.ttl / renewsPerTTL)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			}
			if !k.renew(ctx, requestRelease) {
				return
			}
		}
	}()
}

func (k *lease) renew(ctx context.Context, requestRelease func()) bool {
	asked, err := db.New(k.locker.pool).RenewUploadLease(ctx, db.RenewUploadLeaseParams{
		UploadID: k.name, Holder: k.holder, TtlSeconds: k.locker.ttl.Seconds(),
	})
	switch {
	case ctx.Err() != nil:
		return false
	case errors.Is(err, pgx.ErrNoRows):
		k.locker.log.WarnContext(ctx, "media_upload_lease_lost", "upload_id", k.name)
		requestRelease()
		return false
	case err != nil:
		k.locker.log.WarnContext(ctx, "media_upload_lease_renew_failed", "upload_id", k.name, "error", err.Error())
	case asked:
		requestRelease()
	}
	return true
}

func (k *lease) Unlock() error {
	if k.stop == nil {
		return nil
	}
	k.stop()
	<-k.done
	k.stop = nil
	ctx, cancel := context.WithTimeout(context.Background(), unlockLimit)
	defer cancel()
	if err := db.New(k.locker.pool).DropUploadLease(ctx, db.DropUploadLeaseParams{UploadID: k.name, Holder: k.holder}); err != nil {
		return fmt.Errorf("drop upload lease: %w", err)
	}
	return nil
}
