package presentation

import (
	"errors"
	"strconv"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

const (
	messageUnauthorized = "invalid credentials"
)

type refusal struct {
	err     error
	code    connect.Code
	message string
	reason  errorsv1.ErrorReason
}

var refusals = []refusal{
	{domain.ErrEpochMoved, connect.CodeAborted, "the group epoch moved, process the log and try again", errorsv1.ErrorReason_ERROR_REASON_EPOCH_MOVED},
	{domain.ErrLogMoved, connect.CodeAborted, "another device wrote to the group, read the log and try again", errorsv1.ErrorReason_ERROR_REASON_LOG_MOVED},
	{domain.ErrGroupNotFound, connect.CodeNotFound, "group not found", errorsv1.ErrorReason_ERROR_REASON_GROUP_NOT_FOUND},
	{domain.ErrRemoved, connect.CodePermissionDenied, "the device was removed from the group, it needs a new invite", errorsv1.ErrorReason_ERROR_REASON_DEVICE_REMOVED},
	{domain.ErrGroupExists, connect.CodeAlreadyExists, "group already exists", errorsv1.ErrorReason_ERROR_REASON_GROUP_EXISTS},
	{domain.ErrTooLarge, connect.CodeResourceExhausted, "the payload is too large", errorsv1.ErrorReason_ERROR_REASON_MESSAGE_TOO_LARGE},
	{domain.ErrRoomQuota, connect.CodeResourceExhausted, "the account is in too many rooms or created too many today", errorsv1.ErrorReason_ERROR_REASON_ROOM_QUOTA},
	{domain.ErrLogQuota, connect.CodeResourceExhausted, "the room log is full", errorsv1.ErrorReason_ERROR_REASON_ROOM_LOG_QUOTA},
	{domain.ErrAccountLogQuota, connect.CodeResourceExhausted, "the account log is full", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_LOG_QUOTA},
	{domain.ErrLogServerQuota, connect.CodeResourceExhausted, "the server is full", errorsv1.ErrorReason_ERROR_REASON_ROOM_LOG_SERVER_QUOTA},
	{domain.ErrWelcomeQuota, connect.CodeResourceExhausted, "too many pending welcomes", errorsv1.ErrorReason_ERROR_REASON_WELCOME_QUOTA},
	{domain.ErrProposalQuota, connect.CodeResourceExhausted, "too many proposals of the device in this epoch", errorsv1.ErrorReason_ERROR_REASON_PROPOSAL_QUOTA},
	{domain.ErrInviteQuota, connect.CodeResourceExhausted, "too many live invites", errorsv1.ErrorReason_ERROR_REASON_INVITE_QUOTA},
	{domain.ErrRequestQuota, connect.CodeResourceExhausted, "too many join requests for the invite", errorsv1.ErrorReason_ERROR_REASON_JOIN_REQUEST_QUOTA},
	{domain.ErrInviteNotFound, connect.CodeNotFound, "invite not found or expired", errorsv1.ErrorReason_ERROR_REASON_INVITE_NOT_FOUND},
	{domain.ErrWrongGroup, connect.CodeInvalidArgument, "the message belongs to another group", errorsv1.ErrorReason_ERROR_REASON_MALFORMED},
	{domain.ErrNotAccount, connect.CodePermissionDenied, "the joiner is not the caller", errorsv1.ErrorReason_ERROR_REASON_MALFORMED},
	{domain.ErrMalformed, connect.CodeInvalidArgument, "the request is malformed", errorsv1.ErrorReason_ERROR_REASON_MALFORMED},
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
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "too many requests, retry later", errorsv1.ErrorReason_ERROR_REASON_RATE_LIMITED, meta).WithCause(err)
	}
	for _, r := range refusals {
		if errors.Is(err, r.err) {
			return platform.ErrorWithReason(r.code, r.message, r.reason, nil).WithCause(err)
		}
	}
	return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
}
