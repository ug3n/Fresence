package application

import (
	"context"
	"fmt"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func (r *Rooms) Welcomes(ctx context.Context, caller domain.Device) ([]PendingWelcome, error) {
	ids, size, err := r.store.WelcomeSizes(ctx, caller)
	if err != nil {
		return nil, fmt.Errorf("size welcomes: %w", err)
	}
	if err := r.holdAnswer(ctx, size); err != nil {
		return nil, fmt.Errorf("hold welcomes: %w", err)
	}
	ws, err := r.store.Welcomes(ctx, caller, ids)
	if err != nil {
		return nil, fmt.Errorf("list welcomes: %w", err)
	}
	return ws, nil
}

// Refusals are the caller's join requests that will not be answered; each stays until it asks anew or is welcomed.
func (r *Rooms) Refusals(ctx context.Context, caller domain.Device) ([]JoinRefusal, error) {
	out, err := r.store.Refusals(ctx, caller)
	if err != nil {
		return nil, fmt.Errorf("list refusals: %w", err)
	}
	return out, nil
}

// AckWelcomes reports what the device did with its own Welcomes. A joined one makes the device a member of the group;
// a rejected one drops its pending route. An ack names only the caller's device, so a member cannot confirm anyone else.
func (r *Rooms) AckWelcomes(ctx context.Context, caller domain.Device, joined, rejected []uint64) error {
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		admitted, err := r.withinRoomCap(ctx, caller, joined)
		if err != nil {
			return err
		}
		groups, err := r.store.Ack(ctx, caller, admitted)
		if err != nil {
			return fmt.Errorf("ack joined welcomes: %w", err)
		}
		for _, g := range groups {
			if err := r.confirm(ctx, g, caller); err != nil {
				return err
			}
		}
		groups, err = r.store.Ack(ctx, caller, rejected)
		if err != nil {
			return fmt.Errorf("ack rejected welcomes: %w", err)
		}
		for _, g := range groups {
			if err := r.store.DeletePendingRoute(ctx, g, caller); err != nil {
				return fmt.Errorf("drop pending route: %w", err)
			}
		}
		return nil
	})
}

// withinRoomCap leaves out of joined the Welcomes of rooms past the cap. They stay pending with their routes and the
// ack succeeds, since a client ends its whole Welcome pass at an error. The account lock holds parallel acks to the cap.
func (r *Rooms) withinRoomCap(ctx context.Context, caller domain.Device, joined []uint64) ([]uint64, error) {
	if len(joined) == 0 {
		return nil, nil
	}
	if err := r.store.LockAccount(ctx, caller.Account); err != nil {
		return nil, fmt.Errorf("lock account: %w", err)
	}
	pending, err := r.store.PendingGroups(ctx, caller, joined)
	if err != nil {
		return nil, fmt.Errorf("find welcomed rooms: %w", err)
	}
	held, err := r.countActiveRooms(ctx, caller.Account)
	if err != nil {
		return nil, err
	}
	admitted := make([]uint64, 0, len(pending))
	decided := make(map[string]bool, len(pending))
	for _, w := range pending {
		ok, seen := decided[string(w.Group)]
		if !seen {
			added, err := r.addsRoom(ctx, w.Group, caller.Account)
			if err != nil {
				return nil, err
			}
			ok = !added || held < domain.MaxActiveRooms+domain.MaxActiveRoomsOverrun
			if ok && added {
				held++
			}
			decided[string(w.Group)] = ok
		}
		if ok {
			admitted = append(admitted, w.ID)
		}
	}
	return admitted, nil
}

func (r *Rooms) confirm(ctx context.Context, group []byte, device domain.Device) error {
	before, err := r.store.IsActive(ctx, group, device.Account)
	if err != nil {
		return fmt.Errorf("check account: %w", err)
	}
	ok, err := r.store.ConfirmRoute(ctx, group, device)
	if err != nil {
		return fmt.Errorf("confirm route: %w", err)
	}
	if !ok || before {
		return nil
	}
	return publishMembership(ctx, r.outbox, group, device.Account, true, false)
}
