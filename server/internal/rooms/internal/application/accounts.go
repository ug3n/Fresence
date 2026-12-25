package application

import (
	"context"
	"fmt"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// Accounts follows the life of accounts in rooms. It is apart from Rooms because identity calls it while Rooms asks
// identity about devices, and one type for both would be a dependency cycle.
type Accounts struct {
	store  Store
	tx     platform.TxManager
	outbox platform.Outbox
	clock  platform.Clock
}

func NewAccounts(store Store, tx platform.TxManager, outbox platform.Outbox, clock platform.Clock) *Accounts {
	return &Accounts{store: store, tx: tx, outbox: outbox, clock: clock}
}

// AccountCreated reserves the account group of a new account: anyone who learns the account id can derive the
// group id.
func (a *Accounts) AccountCreated(ctx context.Context, account []byte) error {
	if err := a.store.ReserveAccountGroup(ctx, domain.AccountGroupID(account), account); err != nil {
		return fmt.Errorf("reserve account group: %w", err)
	}
	return nil
}

// ClearGone repeats AccountGone after identity committed and drops the pending Welcomes: a commit running beside
// the end of the account may have stored both. Its invites and join requests go too.
func (a *Accounts) ClearGone(ctx context.Context, account []byte) error {
	return a.clear(ctx, func(ctx context.Context) error {
		if err := a.AccountGone(ctx, account); err != nil {
			return err
		}
		if err := a.store.DeleteAccountWelcomes(ctx, account); err != nil {
			return fmt.Errorf("delete welcomes: %w", err)
		}
		if err := a.dropInvites(ctx, domain.Device{Account: account}); err != nil {
			return err
		}
		if err := a.store.DeleteAccountJoins(ctx, account); err != nil {
			return fmt.Errorf("delete join requests: %w", err)
		}
		return nil
	})
}

// dropInvites refuses the requests that wait on the invites: nobody is left to answer them.
func (a *Accounts) dropInvites(ctx context.Context, of domain.Device) error {
	invites, err := a.store.LockInvitesOf(ctx, of)
	if err != nil {
		return fmt.Errorf("list invites: %w", err)
	}
	for _, id := range invites {
		if err := dropInvite(ctx, a.store, a.outbox, id, a.clock.Now()); err != nil {
			return err
		}
	}
	return nil
}

// ClearRevoked drops the pending Welcomes of a revoked device, which can no longer read them, their routes and its
// invites.
func (a *Accounts) ClearRevoked(ctx context.Context, device domain.Device) error {
	return a.clear(ctx, func(ctx context.Context) error {
		ids, _, err := a.store.WelcomeSizes(ctx, device)
		if err != nil {
			return fmt.Errorf("list welcomes: %w", err)
		}
		groups, err := a.store.Ack(ctx, device, ids)
		if err != nil {
			return fmt.Errorf("delete welcomes: %w", err)
		}
		for _, g := range groups {
			if err := a.store.DeletePendingRoute(ctx, g, device); err != nil {
				return fmt.Errorf("drop pending route: %w", err)
			}
		}
		return a.dropInvites(ctx, device)
	})
}

func (a *Accounts) clear(ctx context.Context, fn func(ctx context.Context) error) error {
	err := a.tx.InTx(ctx, func(ctx context.Context) error {
		if err := a.store.AwaitRecipientWriters(ctx); err != nil {
			return fmt.Errorf("await writers of welcomes: %w", err)
		}
		return fn(ctx)
	})
	if err != nil {
		return fmt.Errorf("transaction: %w", err)
	}
	return nil
}

// AccountGone deletes the routes of a closed or erased account of every group and announces that it left each one.
func (a *Accounts) AccountGone(ctx context.Context, account []byte) error {
	err := a.tx.InTx(ctx, func(ctx context.Context) error {
		heads, err := a.store.ActiveRoomsOf(ctx, account)
		if err != nil {
			return fmt.Errorf("list rooms of the account: %w", err)
		}
		if err := a.store.DeleteAccountRoutes(ctx, account); err != nil {
			return fmt.Errorf("delete routes: %w", err)
		}
		for _, h := range heads {
			if err := publishMembership(ctx, a.outbox, h.ID, account, false, true); err != nil {
				return err
			}
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("transaction: %w", err)
	}
	return nil
}
