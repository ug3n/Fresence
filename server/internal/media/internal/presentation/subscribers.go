package presentation

import (
	"context"

	identityevents "github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
	roomsevents "github.com/ug3n/Fresence/server/internal/rooms/events"
)

// MembershipSubscription takes a room off the media of an owner whose last device left the room; a removal by another
// account is a claim of a member and deletes nothing.
func MembershipSubscription(l *application.Lifecycle) platform.Subscription {
	return platform.Subscription{
		Name: "media_membership_changed", Subject: roomsevents.SubjectMembershipChanged,
		Handle: platform.HandleEvent(func(ctx context.Context, e *roomsevents.MembershipChanged) error {
			if e.GetMember() || !e.GetFinal() {
				return nil
			}
			return l.OwnerLeftRoom(ctx, e.GetAccountId(), e.GetGroupId())
		}),
	}
}

func AccountGoneSubscription(l *application.Lifecycle) platform.Subscription {
	return platform.Subscription{
		Name: "media_account_gone", Subject: identityevents.SubjectAccountGone,
		Handle: platform.HandleEvent(func(ctx context.Context, e *identityevents.AccountGone) error {
			return l.AccountGone(ctx, e.GetAccountId())
		}),
	}
}
