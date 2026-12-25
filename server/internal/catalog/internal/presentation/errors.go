package presentation

import (
	"errors"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	reasonPackID       = "pack_id_invalid"
	reasonPackEmpty    = "pack_empty"
	reasonPackTooLarge = "pack_too_large"
	reasonPackQuota    = "pack_quota"
	reasonPackTaken    = "pack_id_taken"
	reasonPackNotFound = "pack_not_found"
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
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "pack id must be 32 bytes", reasonPackID, nil)
	case errors.Is(err, domain.ErrPackEmpty):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "pack is empty", reasonPackEmpty, nil)
	case errors.Is(err, domain.ErrPackTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "pack is larger than 80 KiB", reasonPackTooLarge, nil)
	case errors.Is(err, domain.ErrPackQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the account pack limit is reached", reasonPackQuota, nil)
	case errors.Is(err, application.ErrPackTaken):
		return platform.ErrorWithReason(connect.CodeAlreadyExists, "the pack id holds other bytes", reasonPackTaken, nil)
	case errors.Is(err, application.ErrPackNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "pack not found", reasonPackNotFound, nil)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}
