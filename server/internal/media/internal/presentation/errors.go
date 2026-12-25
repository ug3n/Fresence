package presentation

import (
	"errors"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	reasonNotFound   = "media_not_found"
	reasonNotOwner   = "media_not_owner"
	reasonBadTTL     = "media_ttl_invalid"
	reasonTTLTooLong = "media_ttl_too_long"
)

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	switch {
	case errors.Is(err, application.ErrNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "media not found", reasonNotFound, nil)
	case errors.Is(err, domain.ErrNotOwner):
		return platform.ErrorWithReason(connect.CodePermissionDenied, "only the owner changes media", reasonNotOwner, nil)
	case errors.Is(err, domain.ErrTTLTooLong):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "lifetime must end within 7 days of creation", reasonTTLTooLong, nil)
	case errors.Is(err, domain.ErrTTL):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "lifetime must be positive and at most 7 days", reasonBadTTL, nil)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}
