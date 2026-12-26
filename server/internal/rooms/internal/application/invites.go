package application

import (
	"bytes"
	"context"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/events"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

func (r *Rooms) RegisterInvite(ctx context.Context, caller domain.Device, group, invite []byte, lifetime time.Duration) (time.Time, error) {
	now := r.clock.Now()
	if err := domain.CheckInvite(group, invite, lifetime); err != nil {
		return time.Time{}, fmt.Errorf("check invite: %w", err)
	}
	if err := takeToken(r.setups, caller); err != nil {
		return time.Time{}, err
	}
	expires := now.Add(lifetime)
	err := r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		if _, err := r.lockedMember(ctx, caller, group); err != nil {
			return err
		}
		inserted, err := r.store.InsertInvite(ctx, group, invite, caller, expires, now)
		if err != nil {
			return fmt.Errorf("register invite: %w", err)
		}
		if !inserted {
			stored, found, err := r.store.LockInvite(ctx, group, invite)
			if err != nil {
				return fmt.Errorf("find invite: %w", err)
			}
			if !found {
				return domain.ErrInviteNotFound
			}
			expires = stored.Expires
			return nil
		}
		n, err := r.store.CountLiveInvites(ctx, caller, now)
		if err != nil {
			return fmt.Errorf("count invites: %w", err)
		}
		if n > domain.MaxLiveInvites {
			return domain.ErrInviteQuota
		}
		if err := r.outbox.Add(ctx, events.SubjectInviteCreated, &events.InviteCreated{GroupId: group, AccountId: caller.Account}); err != nil {
			return fmt.Errorf("publish invite created: %w", err)
		}
		return nil
	})
	return expires, err
}

// RevokeInvite refuses the requests still waiting on the invite.
func (r *Rooms) RevokeInvite(ctx context.Context, caller domain.Device, group, invite []byte) error {
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		if err := r.lockOwnInvite(ctx, caller, group, invite); err != nil {
			return err
		}
		return dropInvite(ctx, r.store, r.outbox, InviteID{Group: group, Invite: invite}, r.clock.Now())
	})
}

func dropInvite(ctx context.Context, store InviteStore, outbox platform.Outbox, id InviteID, now time.Time) error {
	accounts, err := store.RefuseRequestsOfInvite(ctx, id.Group, id.Invite, now)
	if err != nil {
		return fmt.Errorf("refuse waiting requests: %w", err)
	}
	if err := store.DeleteInvite(ctx, id.Group, id.Invite); err != nil {
		return fmt.Errorf("delete invite: %w", err)
	}
	return publishRefused(ctx, outbox, id.Group, accounts)
}

// RefuseJoin is for the device the request is listed to, the one that registered the invite, a member still or not.
func (r *Rooms) RefuseJoin(ctx context.Context, caller domain.Device, group, invite, request []byte) error {
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		if err := r.lockOwnInvite(ctx, caller, group, invite); err != nil {
			return err
		}
		accounts, err := r.store.RefuseRequest(ctx, group, invite, request, r.clock.Now())
		if err != nil {
			return fmt.Errorf("refuse request: %w", err)
		}
		if len(accounts) == 0 {
			return domain.ErrInviteNotFound
		}
		return publishRefused(ctx, r.outbox, group, accounts)
	})
}

// lockOwnInvite answers another device's invite as a missing one, so it tells an outsider nothing.
func (r *Rooms) lockOwnInvite(ctx context.Context, caller domain.Device, group, invite []byte) error {
	found, ok, err := r.store.LockInvite(ctx, group, invite)
	if err != nil {
		return fmt.Errorf("find invite: %w", err)
	}
	if !ok || !bytes.Equal(found.Account, caller.Account) || !bytes.Equal(found.Device, caller.Device) {
		return domain.ErrInviteNotFound
	}
	return nil
}

func takeToken(limiter *platform.KeyedLimiter, caller domain.Device) error {
	if wait := limiter.Take(string(caller.Device)); wait > 0 {
		return RateLimitedError{RetryAfter: wait}
	}
	return nil
}

func publishRefused(ctx context.Context, outbox platform.Outbox, group []byte, accounts [][]byte) error {
	for _, a := range accounts {
		if err := outbox.Add(ctx, events.SubjectJoinRefused, &events.JoinRefused{GroupId: group, AccountId: a}); err != nil {
			return fmt.Errorf("publish join refused: %w", err)
		}
	}
	return nil
}

// forgetJoin drops what waits for the joiner's earlier request, once it is welcomed or asks anew. The request goes
// first: that delete waits for a refusal in flight, which the second then removes.
func (r *Rooms) forgetJoin(ctx context.Context, group []byte, joiner domain.Device) error {
	if err := r.store.DropRequestsOf(ctx, group, joiner); err != nil {
		return fmt.Errorf("drop join request: %w", err)
	}
	if err := r.store.DropRefusal(ctx, group, joiner); err != nil {
		return fmt.Errorf("drop join refusal: %w", err)
	}
	return nil
}

func checkJoinRequest(caller domain.Device, req JoinRequest) error {
	switch {
	case len(req.Group) != domain.GroupIDSize || len(req.Invite) != domain.InviteIDSize || len(req.Request) != domain.RequestIDSize,
		len(req.JoinerAccount) != domain.AccountIDSize || len(req.JoinerKey) != domain.DeviceIDSize || len(req.MAC) != 32:
		return domain.ErrMalformed
	case string(req.JoinerAccount) != string(caller.Account), string(req.JoinerKey) != string(caller.Device):
		return domain.ErrNotAccount
	}
	return nil
}

// lockOpenInvite takes only an invite that has not expired and whose maker is still a member of the room.
func (r *Rooms) lockOpenInvite(ctx context.Context, group, id []byte, now time.Time) (Invite, error) {
	invite, ok, err := r.store.LockInvite(ctx, group, id)
	if err != nil {
		return Invite{}, fmt.Errorf("find invite: %w", err)
	}
	if !ok || !invite.Expires.After(now) {
		return Invite{}, domain.ErrInviteNotFound
	}
	member, err := r.store.IsActive(ctx, group, invite.Account)
	if err != nil {
		return Invite{}, fmt.Errorf("check inviter: %w", err)
	}
	if !member {
		return Invite{}, domain.ErrInviteNotFound
	}
	return invite, nil
}

// RequestJoin holds a request for the registering device until the invite expires; the MAC is the inviter's to check.
func (r *Rooms) RequestJoin(ctx context.Context, caller domain.Device, req JoinRequest) error {
	if err := checkJoinRequest(caller, req); err != nil {
		return err
	}
	if err := takeToken(r.setups, caller); err != nil {
		return err
	}
	return r.inSessionTx(ctx, caller, func(ctx context.Context) error {
		now := r.clock.Now()
		invite, err := r.lockOpenInvite(ctx, req.Group, req.Invite, now)
		if err != nil {
			return err
		}
		held, err := r.store.HoldsRequest(ctx, req)
		if err != nil {
			return fmt.Errorf("find join request: %w", err)
		}
		if held {
			return nil
		}
		if err := r.checkJoinedRooms(ctx, req.Group, req.JoinerAccount); err != nil {
			return err
		}
		// The joiner waits for the answer to its newest request only: a Welcome for an older one would be read as the way in,
		// and the Welcome for the newest, which replaces that leaf, would then be refused.
		if err := r.forgetJoin(ctx, req.Group, domain.Device{Account: req.JoinerAccount, Device: req.JoinerKey}); err != nil {
			return err
		}
		n, ofAccount, err := r.store.CountRequests(ctx, req.Group, req.Invite, req.JoinerAccount)
		if err != nil {
			return fmt.Errorf("count requests: %w", err)
		}
		if n >= domain.MaxRequestsPerInvite || ofAccount >= domain.MaxRequestsPerAccount {
			return domain.ErrRequestQuota
		}
		inserted, err := r.store.InsertRequest(ctx, req, now)
		if err != nil {
			return fmt.Errorf("store request: %w", err)
		}
		if !inserted {
			return nil
		}
		err = r.outbox.Add(ctx, events.SubjectJoinRequested, &events.JoinRequested{GroupId: req.Group, AccountId: invite.Account, DeviceId: invite.Device})
		if err != nil {
			return fmt.Errorf("publish join request: %w", err)
		}
		return nil
	})
}

func (r *Rooms) JoinRequests(ctx context.Context, caller domain.Device) ([]JoinRequest, error) {
	out, err := r.store.Requests(ctx, caller, r.clock.Now())
	if err != nil {
		return nil, fmt.Errorf("list join requests: %w", err)
	}
	return out, nil
}
