package presentation

import (
	"errors"
	"strconv"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type refusal struct {
	err     error
	code    connect.Code
	message string
	reason  string
}

var refusals = []refusal{
	{application.ErrInvalidPushTarget, connect.CodeInvalidArgument, "the push target is malformed", "invalid_push_target"},
	{application.ErrNoStream, connect.CodeFailedPrecondition, "the device has no live stream", "no_stream"},
	{application.ErrBusLost, connect.CodeUnavailable, "the server lost its bus, reconnect", "bus_lost"},
	{application.ErrServerStopping, connect.CodeUnavailable, "the server is stopping, reconnect", "server_stopping"},
	{application.ErrSlowConsumer, connect.CodeUnavailable, "the stream fell behind, reconnect", "stream_overflow"},
	{application.ErrAccessRevoked, connect.CodeUnauthenticated, "the device lost access", "access_revoked"},
	{application.ErrSessionExpired, connect.CodeUnauthenticated, "the session expired, sign in again", "session_expired"},
	{application.ErrStreamReplaced, connect.CodeAborted, "the stream was replaced by a newer one of the device", "stream_replaced"},
	{application.ErrSilent, connect.CodeUnavailable, "the stream went silent, reconnect", "stream_silent"},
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
