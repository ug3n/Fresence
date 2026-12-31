package application

import (
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	sweepInterval = time.Minute
	// UploadIdle is how long an upload may go without a byte before its parts are discarded.
	UploadIdle = time.Hour
	// UploadMaxAge bounds a reservation that is kept active. It stays under the day after which the bucket's
	// lifecycle rule aborts the multipart upload.
	UploadMaxAge = 6 * time.Hour
	// FinishedRetention is how long the reservation of a finished upload stays for its creator to ask about.
	FinishedRetention = time.Hour
	sweepBatch        = 100
	sweepLimit        = 10 * time.Minute
	// No tus request reaches this lease: it takes one only after finding an upload of that id.
	sweepLease = "sweep"
)

// Lifecycle removes what has no reason to stay: expired objects, abandoned uploads, and the media of
// people who left a room or the service.
type Lifecycle struct {
	store  Store
	blobs  Blobs
	locks  UploadLocks
	tx     platform.TxManager
	outbox platform.Outbox
	clock  platform.Clock
	log    *slog.Logger
	freed  *Freed
	wake   chan struct{}
	cancel context.CancelFunc
	done   sync.WaitGroup
}

func NewLifecycle(store Store, blobs Blobs, locks UploadLocks, tx platform.TxManager, outbox platform.Outbox, clock platform.Clock, log *slog.Logger, freed *Freed) *Lifecycle {
	return &Lifecycle{store: store, blobs: blobs, locks: locks, tx: tx, outbox: outbox, clock: clock, log: log, freed: freed, wake: make(chan struct{}, 1)}
}

// Sweep deletes expired objects and abandoned uploads. Replicas race for a lease, and the one that loses does
// nothing. The lease is not a transaction, so none waits for the bucket.
func (l *Lifecycle) Sweep(ctx context.Context) error {
	ctx, cancel := context.WithTimeout(ctx, sweepLimit)
	defer cancel()
	unlock, leader, err := l.locks.TryLock(ctx, []byte(sweepLease))
	if err != nil {
		return fmt.Errorf("take sweep lease: %w", err)
	}
	if !leader {
		return nil
	}
	defer l.release(ctx, []byte(sweepLease), unlock)
	now := l.clock.Now()
	if err := l.sweepExpired(ctx, now); err != nil {
		return fmt.Errorf("sweep: %w", err)
	}
	if err := l.store.CloseUploadsCreatedBefore(ctx, now.Add(-UploadMaxAge)); err != nil {
		return fmt.Errorf("sweep: close old uploads: %w", err)
	}
	if err := l.sweepAbandoned(ctx, now); err != nil {
		return fmt.Errorf("sweep: %w", err)
	}
	if err := l.sweepFinished(ctx, now); err != nil {
		return fmt.Errorf("sweep: %w", err)
	}
	return nil
}

func (l *Lifecycle) release(ctx context.Context, id []byte, unlock func() error) {
	if err := unlock(); err != nil {
		l.log.WarnContext(ctx, "media_upload_unlock_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
	}
}

// eachPage walks the refs of a list once in id order, so those that cannot be removed do not hold back the rest.
func eachPage(list func(after []byte) ([]Ref, error), handle func([]Ref)) error {
	after := []byte{}
	for {
		refs, err := list(after)
		if err != nil {
			return err
		}
		handle(refs)
		if len(refs) < sweepBatch {
			return nil
		}
		after = refs[len(refs)-1].ID
	}
}

func (l *Lifecycle) sweepExpired(ctx context.Context, now time.Time) error {
	err := eachPage(func(after []byte) ([]Ref, error) {
		return l.store.ExpiredObjects(ctx, now, after, sweepBatch)
	}, func(refs []Ref) {
		for _, ref := range refs {
			if err := removeObject(ctx, l.blobs, l.store, l.tx, l.outbox, l.freed, ref); err != nil {
				l.log.WarnContext(ctx, "media_remove_failed", "media_id", hex.EncodeToString(ref.ID), "error", err.Error())
			}
		}
	})
	if err != nil {
		return fmt.Errorf("list expired objects: %w", err)
	}
	return nil
}

func (l *Lifecycle) sweepAbandoned(ctx context.Context, now time.Time) error {
	cutoff := now.Add(-UploadIdle)
	err := eachPage(func(after []byte) ([]Ref, error) {
		return l.store.StaleUploads(ctx, cutoff, after, sweepBatch)
	}, func(refs []Ref) {
		l.discardAll(ctx, refs, func(u Upload) bool { return !u.Finished() && !u.TouchedAt.After(cutoff) })
	})
	if err != nil {
		return fmt.Errorf("list stale uploads: %w", err)
	}
	return nil
}

func (l *Lifecycle) discardAll(ctx context.Context, refs []Ref, due func(Upload) bool) {
	for _, ref := range refs {
		if err := l.discardUnderLease(ctx, ref.ID, due); err != nil {
			l.log.WarnContext(ctx, "media_upload_discard_failed", "media_id", hex.EncodeToString(ref.ID), "error", err.Error())
		}
	}
}

// discardUnderLease re-reads the upload under its lease, because a request may have touched it since the list
// was made. The holder of a closed upload is interrupted: its bytes no longer count against a quota.
func (l *Lifecycle) discardUnderLease(ctx context.Context, id []byte, due func(Upload) bool) error {
	unlock, held, err := l.locks.TryLock(ctx, id)
	if err != nil {
		return fmt.Errorf("take upload lease: %w", err)
	}
	if held {
		defer l.release(ctx, id, unlock)
	}
	upload, err := l.store.Upload(ctx, id)
	if errors.Is(err, ErrUploadNotFound) {
		return nil
	}
	if err != nil {
		return fmt.Errorf("find upload: %w", err)
	}
	switch {
	case !due(upload):
		return nil
	case held:
		return l.dropUpload(ctx, upload)
	case upload.Closed():
		if err := l.locks.Interrupt(ctx, id); err != nil {
			return fmt.Errorf("interrupt upload: %w", err)
		}
	}
	return nil
}

func (l *Lifecycle) sweepFinished(ctx context.Context, now time.Time) error {
	cutoff := now.Add(-FinishedRetention)
	err := eachPage(func(after []byte) ([]Ref, error) {
		return l.store.FinishedUploads(ctx, cutoff, after, sweepBatch)
	}, func(refs []Ref) {
		l.discardAll(ctx, refs, func(u Upload) bool { return u.Finished() && !u.FinishedAt.After(cutoff) })
	})
	if err != nil {
		return fmt.Errorf("list finished uploads: %w", err)
	}
	if err := l.locks.Purge(ctx); err != nil {
		return fmt.Errorf("purge upload leases: %w", err)
	}
	return nil
}

// forgetUploadState runs under the upload's lease, which the request that finished it holds. What it leaves
// goes with the reservation.
func (l *Lifecycle) forgetUploadState(ctx context.Context, id []byte) {
	if err := l.blobs.Forget(ctx, id); err != nil {
		l.log.WarnContext(ctx, "media_upload_forget_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
	}
}

// dropUpload is called under the upload's lease. Without an object row nothing owns the bytes under the object's
// key: CompleteMultipartUpload ran and Finish did not. The bytes count as removed before the release, so a release
// that fails and is retried does not lose them.
func (l *Lifecycle) dropUpload(ctx context.Context, upload Upload) error {
	id := upload.ID
	var removed int64
	_, err := l.store.Object(ctx, id)
	switch {
	case errors.Is(err, ErrNotFound):
		if removed, err = l.removedSize(ctx, id); err != nil {
			return err
		}
		if err := l.blobs.Delete(ctx, id); err != nil {
			return fmt.Errorf("delete unowned object: %w", err)
		}
	case err != nil:
		return fmt.Errorf("find object: %w", err)
	}
	if err := l.blobs.Discard(ctx, id); err != nil {
		return fmt.Errorf("discard parts: %w", err)
	}
	l.freed.add(upload.Owner, removed)
	if err := l.store.Release(ctx, id); err != nil {
		return fmt.Errorf("release upload: %w", err)
	}
	return nil
}

// removedSize asks the storage, at a cost in bucket calls, only when a total cap counts the answer.
func (l *Lifecycle) removedSize(ctx context.Context, id []byte) (int64, error) {
	if !l.freed.capped {
		return 0, nil
	}
	size, err := l.blobs.Size(ctx, id)
	if err != nil {
		return 0, fmt.Errorf("size of upload: %w", err)
	}
	return size, nil
}

// OwnerLeftRoom takes a room off the objects its owner had posted there when leaving and expires those left
// with no room. The event of a leave may run after the owner rejoined and posted again.
func (l *Lifecycle) OwnerLeftRoom(ctx context.Context, owner, room []byte) error {
	leftAt, ok := platform.CommittedAt(ctx)
	if !ok {
		leftAt = l.clock.Now()
	}
	err := l.tx.InTx(ctx, func(ctx context.Context) error {
		objects, err := l.store.ObjectsInRoomOf(ctx, owner, room, leftAt)
		if err != nil {
			return fmt.Errorf("list objects: %w", err)
		}
		for _, o := range objects {
			if o.Kind == domain.KindPicture {
				continue
			}
			left := o.WithoutRoom(room)
			if err := l.store.SetRooms(ctx, o.ID, left.Rooms); err != nil {
				return fmt.Errorf("set rooms: %w", err)
			}
			if !left.Orphaned() {
				continue
			}
			if err := l.store.SetExpiry(ctx, o.ID, l.clock.Now()); err != nil {
				return fmt.Errorf("expire: %w", err)
			}
		}
		platform.AfterCommit(ctx, l.wakeJanitor)
		return nil
	})
	if err != nil {
		return fmt.Errorf("owner left room: %w", err)
	}
	return nil
}

func (l *Lifecycle) dropUploadedCopy(ctx context.Context, id []byte) {
	if err := l.blobs.DropUploaded(ctx, id); err != nil {
		l.log.WarnContext(ctx, "media_upload_copy_drop_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
	}
}

// AccountGone expires every object and closes every upload of a closed or erased account.
func (l *Lifecycle) AccountGone(ctx context.Context, account []byte) error {
	err := l.tx.InTx(ctx, func(ctx context.Context) error {
		if err := l.store.CloseUploadsOf(ctx, account); err != nil {
			return fmt.Errorf("close uploads: %w", err)
		}
		if err := l.store.ExpireObjectsOf(ctx, account, l.clock.Now()); err != nil {
			return fmt.Errorf("expire objects: %w", err)
		}
		platform.AfterCommit(ctx, l.wakeJanitor)
		return nil
	})
	if err != nil {
		return fmt.Errorf("account gone: %w", err)
	}
	return nil
}

// wakeJanitor has the sweep run now for what a transaction has left to remove.
func (l *Lifecycle) wakeJanitor() {
	select {
	case l.wake <- struct{}{}:
	default:
	}
}

func (l *Lifecycle) Start(ctx context.Context) error {
	ctx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	l.cancel = cancel
	l.done.Go(func() {
		ticker := time.NewTicker(sweepInterval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
			case <-l.wake:
			}
			if err := l.Sweep(ctx); err != nil && ctx.Err() == nil {
				l.log.WarnContext(ctx, "media_sweep_failed", "error", err.Error())
			}
		}
	})
	return nil
}

func (l *Lifecycle) Stop(context.Context) error {
	l.cancel()
	l.done.Wait()
	return nil
}
