package application

import (
	"context"
	"fmt"
	"slices"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

type Log struct {
	Entries []Entry
	Head    Head
}

// GetLog serves a page of the log to an account with a route in the group; an account that another account removed
// reads up to the removing commit; a removed device that has read up to its removal is refused.
func (r *Rooms) GetLog(ctx context.Context, caller domain.Device, group []byte, after uint64) (Log, error) {
	if err := r.requireAccess(ctx, caller.Account, group); err != nil {
		return Log{}, err
	}
	head, err := r.store.Head(ctx, group)
	if err != nil {
		return Log{}, fmt.Errorf("group head: %w", err)
	}
	size, err := r.store.LogPageBytes(ctx, group, after, domain.LogPageSize, domain.LogPageBytes)
	if err != nil {
		return Log{}, fmt.Errorf("size log page: %w", err)
	}
	if err := r.holdAnswer(ctx, size); err != nil {
		return Log{}, fmt.Errorf("hold log page: %w", err)
	}
	// Bounded by what was charged: entries that arrive meanwhile wait for the next page.
	entries, err := r.store.LogAfter(ctx, group, after, domain.LogPageSize, size)
	if err != nil {
		return Log{}, fmt.Errorf("read log: %w", err)
	}
	// Read after the entries: an expiry that took one of them out of the page is then already counted.
	expired, err := r.store.Head(ctx, group)
	if err != nil {
		return Log{}, fmt.Errorf("expired seq: %w", err)
	}
	head.ExpiredSeq = expired.ExpiredSeq
	cut, err := r.removalCut(ctx, caller.Account, group)
	if err != nil {
		return Log{}, err
	}
	deviceCut, removed, err := r.store.DeviceRemovedSeq(ctx, group, caller)
	if err != nil {
		return Log{}, fmt.Errorf("check reader: %w", err)
	}
	if removed && after >= deviceCut {
		return Log{}, domain.ErrRemoved
	}
	if cut > 0 {
		entries = slices.DeleteFunc(entries, func(e Entry) bool { return e.Seq > cut })
		head.HeadSeq = min(head.HeadSeq, cut)
		head.ExpiredSeq = min(head.ExpiredSeq, cut)
	}
	return Log{Entries: entries, Head: head}, nil
}

// removalCut is the seq after which an account removed from the group reads nothing; 0 means no cut.
func (r *Rooms) removalCut(ctx context.Context, account, group []byte) (uint64, error) {
	member, err := r.store.IsActive(ctx, group, account)
	if err != nil {
		return 0, fmt.Errorf("check account: %w", err)
	}
	if member {
		return 0, nil
	}
	seq, err := r.store.RemovedSeq(ctx, group, account)
	if err != nil {
		return 0, fmt.Errorf("removal seq: %w", err)
	}
	return seq, nil
}

func (r *Rooms) requireAccess(ctx context.Context, account, group []byte) error {
	ok, err := r.store.EverAdded(ctx, group, account)
	if err != nil {
		return fmt.Errorf("check access: %w", err)
	}
	if !ok {
		return domain.ErrGroupNotFound
	}
	return nil
}
