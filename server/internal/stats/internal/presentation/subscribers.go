package presentation

import (
	"context"

	"google.golang.org/protobuf/proto"

	identityevents "github.com/ug3n/Fresence/server/internal/identity/events"
	mediaevents "github.com/ug3n/Fresence/server/internal/media/events"
	"github.com/ug3n/Fresence/server/internal/platform"
	roomsevents "github.com/ug3n/Fresence/server/internal/rooms/events"
	"github.com/ug3n/Fresence/server/internal/stats/internal/application"
	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
)

func recordOf[T any, P interface {
	*T
	proto.Message
}](name, subject string, kind domain.Kind, account func(P) []byte, recorder *application.Recorder) platform.Subscription {
	return platform.Subscription{
		Name: name, Subject: subject,
		Handle: platform.HandleEvent(func(ctx context.Context, event P) error {
			at, _ := platform.CommittedAt(ctx)
			recorder.RecordAt(account(event), kind, at)
			return nil
		}),
	}
}

func AccountCreatedSubscription(r *application.Recorder) platform.Subscription {
	return recordOf("stats_account_created", identityevents.SubjectAccountCreated, domain.KindAccountCreated,
		(*identityevents.AccountCreated).GetAccountId, r)
}

func DevicePairedSubscription(r *application.Recorder) platform.Subscription {
	return recordOf("stats_device_paired", identityevents.SubjectDevicePaired, domain.KindDevicePaired,
		(*identityevents.DevicePaired).GetAccountId, r)
}

func MediaStoredSubscription(r *application.Recorder) platform.Subscription {
	return recordOf("stats_media_stored", mediaevents.SubjectMediaStored, domain.KindMediaUploaded,
		(*mediaevents.MediaStored).GetAccountId, r)
}

func RoomCreatedSubscription(a *application.RoomActivity) platform.Subscription {
	return platform.Subscription{
		Name: "stats_room_created", Subject: roomsevents.SubjectRoomCreated,
		Handle: platform.HandleEvent(func(ctx context.Context, e *roomsevents.RoomCreated) error {
			at, _ := platform.CommittedAt(ctx)
			return a.Created(ctx, e.GetGroupId(), at)
		}),
	}
}

func MembershipChangedSubscription(a *application.RoomActivity) platform.Subscription {
	return platform.Subscription{
		Name: "stats_membership_changed", Subject: roomsevents.SubjectMembershipChanged,
		Handle: platform.HandleEvent(func(ctx context.Context, e *roomsevents.MembershipChanged) error {
			if !e.GetMember() {
				return nil
			}
			at, _ := platform.CommittedAt(ctx)
			return a.Joined(ctx, e.GetGroupId(), e.GetAccountId(), at)
		}),
	}
}

func InviteCreatedSubscription(r *application.Recorder) platform.Subscription {
	return recordOf("stats_invite_created", roomsevents.SubjectInviteCreated, domain.KindInviteCreated,
		(*roomsevents.InviteCreated).GetAccountId, r)
}

// AccountGoneSubscription deletes the activity of a closed or erased account.
func AccountGoneSubscription(r *application.Recorder) platform.Subscription {
	return platform.Subscription{
		Name: "stats_account_gone", Subject: identityevents.SubjectAccountGone,
		Handle: platform.HandleEvent(func(ctx context.Context, e *identityevents.AccountGone) error {
			return r.Forget(ctx, e.GetAccountId())
		}),
	}
}
