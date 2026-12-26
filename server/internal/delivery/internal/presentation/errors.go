package presentation

import (
	"errors"
	"strconv"

	"connectrpc.com/connect/v2"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type refusal struct {
	err     error
	code    connect.Code
	message string
	reason  errorsv1.ErrorReason
}

var refusals = []refusal{
	{application.ErrInvalidPushTarget, connect.CodeInvalidArgument, "the push target is malformed", errorsv1.ErrorReason_ERROR_REASON_INVALID_PUSH_TARGET},
	{application.ErrNoStream, connect.CodeFailedPrecondition, "the device has no live stream", errorsv1.ErrorReason_ERROR_REASON_NO_STREAM},
	{application.ErrBusLost, connect.CodeUnavailable, "the server lost its bus, reconnect", errorsv1.ErrorReason_ERROR_REASON_BUS_LOST},
	{application.ErrServerStopping, connect.CodeUnavailable, "the server is stopping, reconnect", errorsv1.ErrorReason_ERROR_REASON_SERVER_STOPPING},
	{application.ErrSlowConsumer, connect.CodeUnavailable, "the stream fell behind, reconnect", errorsv1.ErrorReason_ERROR_REASON_STREAM_OVERFLOW},
	{application.ErrAccessRevoked, connect.CodeUnauthenticated, "the device lost access", errorsv1.ErrorReason_ERROR_REASON_ACCESS_REVOKED},
	{application.ErrSessionExpired, connect.CodeUnauthenticated, "the session expired, sign in again", errorsv1.ErrorReason_ERROR_REASON_SESSION_EXPIRED},
	{application.ErrStreamReplaced, connect.CodeAborted, "the stream was replaced by a newer one of the device", errorsv1.ErrorReason_ERROR_REASON_STREAM_REPLACED},
	{application.ErrSilent, connect.CodeUnavailable, "the stream went silent, reconnect", errorsv1.ErrorReason_ERROR_REASON_STREAM_SILENT},
}

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	if limited, ok := errors.AsType[application.RateLimitedError](err); ok {
		meta := map[string]string{"retry_after_ms": strconv.FormatInt(limited.RetryAfter.Milliseconds(), 10)}
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "too many requests, retry later", limited.Reason, meta).WithCause(err)
	}
	for _, r := range refusals {
		if errors.Is(err, r.err) {
			return platform.ErrorWithReason(r.code, r.message, r.reason, nil).WithCause(err)
		}
	}
	return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
}
