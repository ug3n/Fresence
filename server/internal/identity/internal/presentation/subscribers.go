package presentation

import (
	"context"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
	roomsevents "github.com/ug3n/Fresence/server/internal/rooms/events"
)

// MembershipSubscription links the members of a room that someone just joined.
func MembershipSubscription(l *application.Linking) platform.Subscription {
	return platform.Subscription{
		Name: "identity_membership_changed", Subject: roomsevents.SubjectMembershipChanged,
		Handle: platform.HandleEvent(func(ctx context.Context, e *roomsevents.MembershipChanged) error {
			if !e.GetMember() {
				return nil
			}
			return l.RoomJoined(ctx, e.GetGroupId())
		}),
	}
}
