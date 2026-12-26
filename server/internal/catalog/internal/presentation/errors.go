package presentation

import (
	"errors"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	if unlinked, ok := errors.AsType[platform.UnlinkedError](err); ok {
		return unlinked.Connect()
	}
	if errors.Is(err, platform.ErrSessionEnded) {
		return platform.InvalidCredentials()
	}
	return toConnectReasoned(err)
}

func toConnectReasoned(err error) error {
	switch {
	case errors.Is(err, domain.ErrPackID):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "pack id must be 32 bytes", errorsv1.ErrorReason_ERROR_REASON_PACK_ID_INVALID, nil)
	case errors.Is(err, domain.ErrPackEmpty):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "pack is empty", errorsv1.ErrorReason_ERROR_REASON_PACK_EMPTY, nil)
	case errors.Is(err, domain.ErrPackTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "pack is larger than 80 KiB", errorsv1.ErrorReason_ERROR_REASON_PACK_TOO_LARGE, nil)
	case errors.Is(err, domain.ErrPackQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the account pack limit is reached", errorsv1.ErrorReason_ERROR_REASON_PACK_QUOTA, nil)
	case errors.Is(err, application.ErrPackTaken):
		return platform.ErrorWithReason(connect.CodeAlreadyExists, "the pack id holds other bytes", errorsv1.ErrorReason_ERROR_REASON_PACK_ID_TAKEN, nil)
	case errors.Is(err, application.ErrPackNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "pack not found", errorsv1.ErrorReason_ERROR_REASON_PACK_NOT_FOUND, nil)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}
