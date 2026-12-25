package presentation

import (
	"context"

	identityevents "github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// AccountGoneSubscription clears an erased or closed account. A closed one already left its rooms in identity's
// closing transaction.
func AccountGoneSubscription(a *application.Accounts) platform.Subscription {
	return platform.Subscription{
		Name: "rooms_account_gone", Subject: identityevents.SubjectAccountGone,
		Handle: platform.HandleEvent(func(ctx context.Context, e *identityevents.AccountGone) error {
			return a.ClearGone(ctx, e.GetAccountId())
		}),
	}
}

func DeviceRevokedSubscription(a *application.Accounts) platform.Subscription {
	return platform.Subscription{
		Name: "rooms_device_revoked", Subject: identityevents.SubjectDeviceRevoked,
		Handle: platform.HandleEvent(func(ctx context.Context, e *identityevents.DeviceRevoked) error {
			return a.ClearRevoked(ctx, domain.Device{Account: e.GetAccountId(), Device: e.GetDeviceId()})
		}),
	}
}
