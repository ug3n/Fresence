package application

import (
	"bytes"
	"context"
	"fmt"

	"github.com/ug3n/Fresence/server/internal/rooms/events"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func (r *Rooms) CreateGroup(ctx context.Context, caller domain.Device, group []byte) error {
	if len(group) != domain.GroupIDSize || !caller.Valid() {
		return domain.ErrMalformed
	}
	if err := takeToken(r.setups, caller); err != nil {
		return err
	}
	limits, tier := r.tiers.Limits(ctx, caller.Account)
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		if err := r.checkReservation(ctx, caller.Account, group); err != nil {
			return err
		}
		if err := r.store.LockAccount(ctx, caller.Account); err != nil {
			return fmt.Errorf("lock account: %w", err)
		}
		if err := r.checkRooms(ctx, caller.Account, group, limits, tier); err != nil {
			return err
		}
		if err := r.store.InsertGroup(ctx, group, domain.ChargedAccount(group, caller.Account), r.clock.Now()); err != nil {
			return fmt.Errorf("create group: %w", err)
		}
		if err := r.store.SetRoute(ctx, group, caller, domain.RouteMember, 0); err != nil {
			return fmt.Errorf("route creator: %w", err)
		}
		if err := r.outbox.Add(ctx, events.SubjectRoomCreated, &events.RoomCreated{GroupId: group}); err != nil {
			return fmt.Errorf("publish room created: %w", err)
		}
		return publishMembership(ctx, r.outbox, group, caller.Account, true, false)
	})
}

func (r *Rooms) checkReservation(ctx context.Context, account, group []byte) error {
	owner, reserved, err := r.store.AccountGroupOwner(ctx, group)
	if err != nil {
		return fmt.Errorf("check reservation: %w", err)
	}
	if reserved && !bytes.Equal(owner, account) {
		return domain.ErrNotAccount
	}
	return nil
}

// LeaveGroup marks the routes as removed instead of deleting them: the other devices of the account still read the log up
// to here and then learn that they are out.
func (r *Rooms) LeaveGroup(ctx context.Context, caller domain.Device, group []byte) error {
	if domain.IsAccountGroup(group, caller.Account) {
		return fmt.Errorf("%w: the account group cannot be left", domain.ErrMalformed)
	}
	if err := takeToken(r.messages, caller); err != nil {
		return fmt.Errorf("leave group: %w", err)
	}
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		head, err := r.lockedMember(ctx, caller, group)
		if err != nil {
			return err
		}
		if err := r.store.RemoveAccountRoutes(ctx, group, caller.Account, head.HeadSeq); err != nil {
			return fmt.Errorf("remove routes: %w", err)
		}
		return publishMembership(ctx, r.outbox, group, caller.Account, false, false)
	})
}

func (r *Rooms) ListRooms(ctx context.Context, account []byte) ([]Head, error) {
	heads, err := r.store.RoomsOf(ctx, account)
	if err != nil {
		return nil, fmt.Errorf("list rooms: %w", err)
	}
	return heads, nil
}
