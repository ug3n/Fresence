package presentation

import (
	"errors"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	switch {
	case errors.Is(err, application.ErrNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "media not found", errorsv1.ErrorReason_ERROR_REASON_MEDIA_NOT_FOUND, nil)
	case errors.Is(err, domain.ErrNotOwner):
		return platform.ErrorWithReason(connect.CodePermissionDenied, "only the owner changes media", errorsv1.ErrorReason_ERROR_REASON_MEDIA_NOT_OWNER, nil)
	case errors.Is(err, domain.ErrTTLTooLong):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "lifetime must end within 7 days of creation", errorsv1.ErrorReason_ERROR_REASON_MEDIA_TTL_TOO_LONG, nil)
	case errors.Is(err, domain.ErrTTL):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "lifetime must be positive and at most 7 days", errorsv1.ErrorReason_ERROR_REASON_MEDIA_TTL_INVALID, nil)
	case errors.Is(err, domain.ErrNoLifetime):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a tile picture has no lifetime", errorsv1.ErrorReason_ERROR_REASON_MEDIA_TTL_INVALID, nil)
	case errors.Is(err, domain.ErrNotPicture):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "only a tile picture has its rooms replaced", errorsv1.ErrorReason_ERROR_REASON_MEDIA_KIND_INVALID, nil)
	case errors.Is(err, domain.ErrPictureRooms):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a tile picture names at most 50 distinct rooms", errorsv1.ErrorReason_ERROR_REASON_MEDIA_ROOMS_INVALID, nil)
	case errors.Is(err, application.ErrNotMember):
		return platform.ErrorWithReason(connect.CodeNotFound, "the account is not a member of every named room", errorsv1.ErrorReason_ERROR_REASON_MEDIA_NOT_MEMBER, nil)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}
