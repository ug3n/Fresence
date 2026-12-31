package delivery

import (
	"context"
	"fmt"

	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	identityevents "github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/platform"
	roomsevents "github.com/ug3n/Fresence/server/internal/rooms/events"
)

type deps struct {
	fx.In
	Hub      *application.Hub
	Targets  *application.PushTargets
	Wakes    *application.Wakes
	Presence *application.Presence
}

func subscription[T any, P interface {
	*T
	proto.Message
}](name, subject string, apply func(d deps, ctx context.Context, event P) error) fx.Option {
	return platform.ProvideSubscriber(func(d deps) platform.Subscription {
		return platform.Subscription{
			Name: name, Subject: subject,
			Handle: platform.HandleEvent(func(ctx context.Context, e P) error { return apply(d, ctx, e) }),
		}
	})
}

// The relays run in one replica per event and put it on the core subjects every replica listens to.
var subscriptions = fx.Options(
	subscription(
		"delivery_device_revoked", identityevents.SubjectDeviceRevoked,
		func(d deps, ctx context.Context, e *identityevents.DeviceRevoked) error {
			if err := d.Targets.RevokeDevice(ctx, e.GetDeviceId()); err != nil {
				return fmt.Errorf("revoke push target: %w", err)
			}
			if err := d.Hub.RelayAccessLost(ctx, e.GetAccountId(), e.GetDeviceId()); err != nil {
				return fmt.Errorf("end streams of the device: %w", err)
			}
			if err := d.Presence.ForgetDevice(ctx, e.GetAccountId(), e.GetDeviceId()); err != nil {
				return fmt.Errorf("forget the revoked device: %w", err)
			}
			return nil
		}),
	subscription(
		"delivery_account_gone", identityevents.SubjectAccountGone,
		func(d deps, ctx context.Context, e *identityevents.AccountGone) error {
			return closeAccount(ctx, d, e.GetAccountId())
		}),
	subscription(
		"delivery_membership_changed", roomsevents.SubjectMembershipChanged,
		func(d deps, ctx context.Context, e *roomsevents.MembershipChanged) error {
			payload, err := proto.Marshal(e)
			if err != nil {
				return fmt.Errorf("marshal membership notice: %w", err)
			}
			return d.Hub.RelayMembership(ctx, e.GetAccountId(), payload)
		}),
	subscription(
		"delivery_join_requested", roomsevents.SubjectJoinRequested,
		func(d deps, ctx context.Context, e *roomsevents.JoinRequested) error {
			payload, err := proto.Marshal(e)
			if err != nil {
				return fmt.Errorf("marshal join request notice: %w", err)
			}
			if err := d.Hub.RelayJoinRequest(ctx, e.GetAccountId(), payload); err != nil {
				return fmt.Errorf("relay join request: %w", err)
			}
			if err := d.Wakes.DeliverToDevice(ctx, e.GetAccountId(), e.GetDeviceId()); err != nil {
				return fmt.Errorf("wake the inviting device: %w", err)
			}
			return nil
		}),
	subscription(
		"delivery_join_refused", roomsevents.SubjectJoinRefused,
		func(d deps, ctx context.Context, e *roomsevents.JoinRefused) error {
			return d.Hub.RelayWelcome(ctx, e.GetAccountId(), e.GetGroupId(), 0)
		}),
	subscription(
		"delivery_group_log_appended", roomsevents.SubjectEventAppended,
		func(d deps, ctx context.Context, e *roomsevents.EventAppended) error {
			if err := d.Hub.RelayGroupLog(ctx, e.GetGroupId(), e.GetSeq()); err != nil {
				return fmt.Errorf("relay group log: %w", err)
			}
			for _, account := range e.GetWelcomedAccounts() {
				if err := d.Hub.RelayWelcome(ctx, account, e.GetGroupId(), e.GetSeq()); err != nil {
					return fmt.Errorf("relay welcome: %w", err)
				}
			}
			return nil
		}),
	subscription(
		"delivery_group_log_wake", roomsevents.SubjectEventAppended,
		func(d deps, ctx context.Context, e *roomsevents.EventAppended) error {
			if e.GetQuiet() {
				return nil
			}
			if err := d.Wakes.Deliver(ctx, e.GetGroupId(), e.GetSenderDevice()); err != nil {
				return fmt.Errorf("wake devices: %w", err)
			}
			if err := d.Wakes.DeliverTo(ctx, e.GetWelcomedAccounts(), e.GetSenderDevice()); err != nil {
				return fmt.Errorf("wake welcomed devices: %w", err)
			}
			return nil
		}),
	subscription(
		"delivery_chain_appended", identityevents.SubjectChainAppended,
		func(d deps, ctx context.Context, e *identityevents.ChainAppended) error {
			return d.Hub.RelayChain(ctx, e.GetAccountId(), e.GetSeq())
		}),
)

func closeAccount(ctx context.Context, d deps, account []byte) error {
	if err := d.Targets.CloseAccount(ctx, account); err != nil {
		return fmt.Errorf("close push targets: %w", err)
	}
	if err := d.Hub.RelayAccessLost(ctx, account, nil); err != nil {
		return fmt.Errorf("end streams of the account: %w", err)
	}
	if err := d.Presence.Forget(ctx, account); err != nil {
		return fmt.Errorf("forget the closed account: %w", err)
	}
	return nil
}
