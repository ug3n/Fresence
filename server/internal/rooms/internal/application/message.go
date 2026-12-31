package application

import (
	"context"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// SendMessage appends an application message or a by-reference proposal at the stored epoch. A message with a slot
// takes the place of the entry the device sent with it before. A nil readSeq asks for no check of what others wrote.
func (r *Rooms) SendMessage(ctx context.Context, caller domain.Device, group []byte, epoch uint64, message, slot []byte, readSeq *uint64, quiet bool) (uint64, error) {
	entry, err := domain.CheckMessage(group, message, mls.SendMessage)
	if err != nil {
		return 0, fmt.Errorf("check message: %w", err)
	}
	if entry.Epoch != epoch {
		return 0, fmt.Errorf("%w: header epoch %d, call epoch %d", domain.ErrMalformed, entry.Epoch, epoch)
	}
	if err := domain.CheckOptions(slot, quiet, entry.Kind); err != nil {
		return 0, fmt.Errorf("check slot and quiet: %w", err)
	}
	if wait := r.admitMessage(ctx, caller, entry.Kind); wait > 0 {
		return 0, RateLimitedError{RetryAfter: wait}
	}
	var seq uint64
	limits, tier := r.tiers.Limits(ctx, caller.Account)
	err = r.inTx(ctx, func(ctx context.Context) error {
		if err := r.checkSender(ctx, caller); err != nil {
			return err
		}
		head, err := r.lockedMember(ctx, caller, group)
		if err != nil {
			return err
		}
		if err := r.checkPosition(ctx, caller, group, head, epoch, readSeq); err != nil {
			return err
		}
		// Before the caps, so that a rewrite is measured against the log without the entry it replaces.
		if err := r.dropSlot(ctx, caller, group, slot, &head); err != nil {
			return err
		}
		if err := r.checkLogCap(ctx, caller, group, head, len(message), limits, tier); err != nil {
			return err
		}
		if entry.Kind == domain.KindProposal {
			n, err := r.store.CountProposals(ctx, group, epoch, caller.Device)
			if err != nil {
				return fmt.Errorf("count proposals: %w", err)
			}
			if n >= domain.MaxProposalsPerEpoch {
				return domain.ErrProposalQuota
			}
		}
		seq = head.HeadSeq + 1
		if err := r.store.AppendMessage(ctx, group, seq, epoch, entry.Kind, caller.Device, message, slot, r.clock.Now()); err != nil {
			return fmt.Errorf("store message: %w", err)
		}
		return r.publishAppended(ctx, group, seq, caller.Device, quiet)
	})
	if err != nil {
		return 0, fmt.Errorf("send message: %w", err)
	}
	return seq, nil
}

// admitMessage returns how long the caller waits before this send, zero when it may go on.
func (r *Rooms) admitMessage(ctx context.Context, caller domain.Device, kind domain.Kind) time.Duration {
	// A proposal is how a member leaves and an epoch holds few of them, so only application messages wait.
	if kind == domain.KindApplication && r.backlog.Over(ctx, r.outboxCap) {
		return domain.OutboxFullRetry
	}
	return r.takeMessage(caller)
}

// takeMessage spends a token of the device and one of the account; a refusal by either spends neither, apart from
// a race of two devices for the last token of the account.
func (r *Rooms) takeMessage(caller domain.Device) time.Duration {
	account := string(caller.Account)
	if wait := r.accountMessages.Wait(account, 1); wait > 0 {
		return wait
	}
	if wait := r.messages.Take(string(caller.Device)); wait > 0 {
		return wait
	}
	return r.accountMessages.Take(account)
}

// checkSender refuses a message that ends after its session. Without the lock of CheckSession, which slows every
// send, one may still commit beside the end of its session: it counts as sent just before, and unlike a route or
// a request it leaves nothing for account_gone to clean up.
func (r *Rooms) checkSender(ctx context.Context, caller domain.Device) error {
	active, err := r.devices.DeviceActiveUnlocked(ctx, caller.Account, caller.Device)
	if err != nil {
		return fmt.Errorf("check sender: %w", err)
	}
	if !active {
		return platform.ErrSessionEnded
	}
	return nil
}

func (r *Rooms) checkPosition(ctx context.Context, caller domain.Device, group []byte, head Head, epoch uint64, readSeq *uint64) error {
	if head.Epoch != epoch {
		return domain.ErrEpochMoved
	}
	if readSeq == nil || *readSeq >= head.HeadSeq {
		return nil
	}
	unread, err := r.store.HasMessageOfOthersAfter(ctx, group, *readSeq, caller.Device)
	if err != nil {
		return fmt.Errorf("check read position: %w", err)
	}
	if unread {
		return domain.ErrLogMoved
	}
	return nil
}

func (r *Rooms) dropSlot(ctx context.Context, caller domain.Device, group, slot []byte, head *Head) error {
	if len(slot) == 0 {
		return nil
	}
	size, found, err := r.store.DropSlot(ctx, group, caller.Device, slot)
	if err != nil {
		return fmt.Errorf("replace slot: %w", err)
	}
	if found {
		head.Log = head.Log.Minus(domain.LogUsage{Events: 1, Bytes: size})
	}
	return nil
}
