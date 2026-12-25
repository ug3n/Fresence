package presentation

import (
	"context"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	identityevents "github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// AccountGoneSubscription deletes the packs of a closed or erased account.
func AccountGoneSubscription(p *application.Packs) platform.Subscription {
	return platform.Subscription{
		Name: "catalog_account_gone", Subject: identityevents.SubjectAccountGone,
		Handle: platform.HandleEvent(func(ctx context.Context, e *identityevents.AccountGone) error {
			return p.OwnerGone(ctx, e.GetAccountId())
		}),
	}
}
