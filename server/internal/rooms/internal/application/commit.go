package application

import (
	"bytes"
	"context"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

type Sent struct {
	Seq   uint64
	Epoch uint64
}

// SendCommit accepts the commit only at the stored epoch, moves the epoch, stores the Welcomes and routes the meta in one transaction.
func (r *Rooms) SendCommit(ctx context.Context, caller domain.Device, group []byte, epoch uint64, commit []byte, welcomes []domain.Welcome, meta domain.Meta) (Sent, error) {
	if err := checkCommit(group, epoch, commit, welcomes, meta); err != nil {
		return Sent{}, err
	}
	if err := takeToken(r.commits, caller); err != nil {
		return Sent{}, fmt.Errorf("send commit: %w", err)
	}
	var sent Sent
	err := r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		head, err := r.lockedMember(ctx, caller, group)
		if err != nil {
			return err
		}
		if err := checkAccountGroupCommit(caller, group, meta); err != nil {
			return err
		}
		if head.Epoch != epoch {
			resent, err := r.resentCommit(ctx, caller, group, epoch, commit)
			if err != nil {
				return err
			}
			sent = resent
			return nil
		}
		now := r.clock.Now()
		if !head.LastTime.IsZero() && now.Sub(head.LastTime) < r.commitGap {
			return RateLimitedError{RetryAfter: r.commitGap - now.Sub(head.LastTime)}
		}
		smallRemoval, err := r.isSmallRemoval(ctx, group, len(commit)+welcomeBytes(welcomes), meta)
		if err != nil {
			return err
		}
		if err := r.checkWelcomes(ctx, caller.Account, welcomes, smallRemoval); err != nil {
			return err
		}
		if err := r.checkCommitBudget(ctx, caller, group, head, len(commit), smallRemoval); err != nil {
			return err
		}
		if err := r.admitWelcomes(ctx, group, caller.Account, welcomes); err != nil {
			return err
		}
		seq := head.HeadSeq + 1
		if err := r.appendCommit(ctx, caller, group, seq, epoch, commit, welcomes, meta, now); err != nil {
			return err
		}
		sent = Sent{Seq: seq, Epoch: epoch + 1}
		return nil
	})
	if err != nil {
		return Sent{}, fmt.Errorf("send commit: %w", err)
	}
	return sent, nil
}

func (r *Rooms) appendCommit(ctx context.Context, caller domain.Device, group []byte, seq, epoch uint64, commit []byte, welcomes []domain.Welcome, meta domain.Meta, now time.Time) error {
	touched := touchedAccounts(meta)
	before, err := r.activity(ctx, group, touched)
	if err != nil {
		return err
	}
	if err := r.store.AppendCommit(ctx, group, seq, epoch, caller.Device, commit, now); err != nil {
		return fmt.Errorf("store commit: %w", err)
	}
	if err := r.addWelcomes(ctx, group, caller.Account, welcomes, now); err != nil {
		return err
	}
	if err := r.route(ctx, group, caller, seq, meta); err != nil {
		return err
	}
	if err := r.publishAppended(ctx, group, seq, caller.Device, false, welcomes...); err != nil {
		return err
	}
	return r.publishChanges(ctx, group, touched, before)
}

func (r *Rooms) addWelcomes(ctx context.Context, group, sender []byte, welcomes []domain.Welcome, now time.Time) error {
	for _, w := range welcomes {
		if err := r.store.AddWelcome(ctx, group, sender, w, now); err != nil {
			return fmt.Errorf("store welcome: %w", err)
		}
		if err := r.forgetJoin(ctx, group, w.To); err != nil {
			return err
		}
	}
	return nil
}

// resentCommit answers a byte-equal resend of the stored commit of the epoch, by the device that made it, with the original
// result: a client whose reply was lost learns the outcome instead of an epoch_moved it cannot tell from a lost race.
func (r *Rooms) resentCommit(ctx context.Context, caller domain.Device, group []byte, epoch uint64, commit []byte) (Sent, error) {
	stored, found, err := r.store.CommitAt(ctx, group, epoch)
	if err != nil {
		return Sent{}, fmt.Errorf("find commit: %w", err)
	}
	if !found || !bytes.Equal(stored.Sender, caller.Device) || !bytes.Equal(stored.Message, commit) {
		return Sent{}, domain.ErrEpochMoved
	}
	return Sent{Seq: stored.Seq, Epoch: epoch + 1}, nil
}

func checkCommit(group []byte, epoch uint64, commit []byte, welcomes []domain.Welcome, meta domain.Meta) error {
	entry, err := domain.CheckMessage(group, commit, mls.SendCommit)
	if err != nil {
		return fmt.Errorf("check commit: %w", err)
	}
	if entry.Epoch != epoch {
		return fmt.Errorf("%w: header epoch %d, call epoch %d", domain.ErrMalformed, entry.Epoch, epoch)
	}
	if err := domain.CheckWelcomes(welcomes); err != nil {
		return fmt.Errorf("check welcomes: %w", err)
	}
	if err := domain.CheckMeta(meta); err != nil {
		return fmt.Errorf("check meta: %w", err)
	}
	if err := domain.CheckAddedHaveWelcomes(meta, welcomes); err != nil {
		return fmt.Errorf("check added devices: %w", err)
	}
	return nil
}

// route records what a commit's meta claims. A removal by a device of the same account is final; a removal by another
// account only stops what the server sends to the device, and an addition stays pending until the device acknowledges
// its Welcome.
func (r *Rooms) route(ctx context.Context, group []byte, sender domain.Device, seq uint64, meta domain.Meta) error {
	for _, d := range meta.Removed {
		if bytes.Equal(d.Account, sender.Account) {
			if err := r.store.DeleteRoute(ctx, group, d); err != nil {
				return fmt.Errorf("route removal: %w", err)
			}
			continue
		}
		state, found, err := r.store.RouteOf(ctx, group, d)
		if err != nil {
			return fmt.Errorf("route removal: %w", err)
		}
		if !found || state == domain.RouteRemoved {
			continue
		}
		if err := r.store.SetRoute(ctx, group, d, domain.RouteRemoved, seq); err != nil {
			return fmt.Errorf("route removal: %w", err)
		}
	}
	for _, d := range meta.Added {
		state, found, err := r.store.RouteOf(ctx, group, d)
		if err != nil {
			return fmt.Errorf("route addition: %w", err)
		}
		if found && state != domain.RouteRemoved {
			continue
		}
		if err := r.store.SetRoute(ctx, group, d, domain.RoutePending, 0); err != nil {
			return fmt.Errorf("route addition: %w", err)
		}
	}
	return nil
}

func touchedAccounts(meta domain.Meta) [][]byte {
	seen := map[string]bool{}
	var out [][]byte
	for _, d := range append(append([]domain.Device{}, meta.Added...), meta.Removed...) {
		if !seen[string(d.Account)] {
			seen[string(d.Account)] = true
			out = append(out, d.Account)
		}
	}
	return out
}

func (r *Rooms) activity(ctx context.Context, group []byte, accounts [][]byte) (map[string]bool, error) {
	out := make(map[string]bool, len(accounts))
	for _, a := range accounts {
		active, err := r.store.IsActive(ctx, group, a)
		if err != nil {
			return nil, fmt.Errorf("check account: %w", err)
		}
		out[string(a)] = active
	}
	return out, nil
}

func (r *Rooms) publishChanges(ctx context.Context, group []byte, accounts [][]byte, before map[string]bool) error {
	for _, a := range accounts {
		now, err := r.store.IsActive(ctx, group, a)
		if err != nil {
			return fmt.Errorf("check account: %w", err)
		}
		if now == before[string(a)] {
			continue
		}
		routed, err := r.store.EverAdded(ctx, group, a)
		if err != nil {
			return fmt.Errorf("check route: %w", err)
		}
		if err := publishMembership(ctx, r.outbox, group, a, now, !now && !routed); err != nil {
			return err
		}
	}
	return nil
}
