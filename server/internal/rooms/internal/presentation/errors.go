package presentation

import (
	"errors"
	"strconv"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

const (
	ReasonEpochMoved     = "epoch_moved"
	ReasonGroupNotFound  = "group_not_found"
	ReasonGroupExists    = "group_exists"
	ReasonRemoved        = "device_removed"
	ReasonTooLarge       = "message_too_large"
	ReasonRateLimited    = "rate_limited"
	ReasonRoomQuota      = "room_quota"
	ReasonLogQuota       = "room_log_quota"
	ReasonAccountQuota   = "account_log_quota"
	ReasonLogServerQuota = "room_log_server_quota"
	ReasonWelcomeQuota   = "welcome_quota"
	ReasonProposalQuota  = "proposal_quota"
	ReasonInviteQuota    = "invite_quota"
	ReasonRequestQuota   = "join_request_quota"
	ReasonInviteNotFound = "invite_not_found"
	ReasonMalformed      = "malformed"

	messageUnauthorized = "invalid credentials"
)

type refusal struct {
	err     error
	code    connect.Code
	message string
	reason  string
}

var refusals = []refusal{
	{domain.ErrEpochMoved, connect.CodeAborted, "the group epoch moved, process the log and try again", ReasonEpochMoved},
	{domain.ErrGroupNotFound, connect.CodeNotFound, "group not found", ReasonGroupNotFound},
	{domain.ErrRemoved, connect.CodePermissionDenied, "the device was removed from the group, it needs a new invite", ReasonRemoved},
	{domain.ErrGroupExists, connect.CodeAlreadyExists, "group already exists", ReasonGroupExists},
	{domain.ErrTooLarge, connect.CodeResourceExhausted, "the payload is too large", ReasonTooLarge},
	{domain.ErrRoomQuota, connect.CodeResourceExhausted, "the account is in too many rooms or created too many today", ReasonRoomQuota},
	{domain.ErrLogQuota, connect.CodeResourceExhausted, "the room log is full", ReasonLogQuota},
	{domain.ErrAccountLogQuota, connect.CodeResourceExhausted, "the account log is full", ReasonAccountQuota},
	{domain.ErrLogServerQuota, connect.CodeResourceExhausted, "the server is full", ReasonLogServerQuota},
	{domain.ErrWelcomeQuota, connect.CodeResourceExhausted, "too many pending welcomes", ReasonWelcomeQuota},
	{domain.ErrProposalQuota, connect.CodeResourceExhausted, "too many proposals of the device in this epoch", ReasonProposalQuota},
	{domain.ErrInviteQuota, connect.CodeResourceExhausted, "too many live invites", ReasonInviteQuota},
	{domain.ErrRequestQuota, connect.CodeResourceExhausted, "too many join requests for the invite", ReasonRequestQuota},
	{domain.ErrInviteNotFound, connect.CodeNotFound, "invite not found or expired", ReasonInviteNotFound},
	{domain.ErrWrongGroup, connect.CodeInvalidArgument, "the message belongs to another group", ReasonMalformed},
	{domain.ErrNotAccount, connect.CodePermissionDenied, "the joiner is not the caller", ReasonMalformed},
	{domain.ErrMalformed, connect.CodeInvalidArgument, "the request is malformed", ReasonMalformed},
}

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	if errors.Is(err, platform.ErrSessionEnded) {
		return platform.InvalidCredentials().WithCause(err)
	}
	if unlinked, ok := errors.AsType[platform.UnlinkedError](err); ok {
		return unlinked.Connect()
	}
	// Platform has already worded it for the client, as platform.HoldLargeAnswer does.
	if refused, ok := errors.AsType[*connect.Error](err); ok {
		return refused
	}
	if limited, ok := errors.AsType[application.RateLimitedError](err); ok {
		meta := map[string]string{"retry_after_ms": strconv.FormatInt(limited.RetryAfter.Milliseconds(), 10)}
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "too many requests, retry later", ReasonRateLimited, meta).WithCause(err)
	}
	for _, r := range refusals {
		if errors.Is(err, r.err) {
			return platform.ErrorWithReason(r.code, r.message, r.reason, nil).WithCause(err)
		}
	}
	return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
}
