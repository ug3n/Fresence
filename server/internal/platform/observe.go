package platform

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"runtime/debug"
	"slices"
	"time"

	"connectrpc.com/connect/v2"
)

var errPanic = errors.New("panic")

func RecoveryInterceptor(next connect.ServerFunc) connect.ServerFunc {
	return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) (err error) {
		defer func() {
			if r := recover(); r != nil {
				err = connect.NewError(connect.CodeInternal, "internal error").
					WithCause(fmt.Errorf("%w: %v\n%s", errPanic, r, debug.Stack()))
			}
		}()
		return canceledAsCode(next(ctx, spec, stream))
	}
}

// The request timeout of Heroku's router.
const defaultUnaryTimeout = 30 * time.Second

// DeadlineInterceptor bounds a unary call; a stream such as Subscribe lives as long as its client.
func DeadlineInterceptor(timeout time.Duration) connect.ServerInterceptor {
	return func(next connect.ServerFunc) connect.ServerFunc {
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			if spec.StreamType != connect.StreamTypeUnary {
				return next(ctx, spec, stream)
			}
			ctx, cancel := context.WithTimeout(ctx, timeout)
			defer cancel()
			err := next(ctx, spec, stream)
			if err != nil && errors.Is(ctx.Err(), context.DeadlineExceeded) {
				return connect.NewError(connect.CodeDeadlineExceeded, "deadline exceeded").WithCause(err)
			}
			return err
		}
	}
}

func canceledAsCode(err error) error {
	if err != nil && connect.CodeOf(err) == connect.CodeInternal && errors.Is(err, context.Canceled) {
		return connect.NewError(connect.CodeCanceled, "canceled").WithCause(err)
	}
	return err
}

func LoggingInterceptor(log *slog.Logger, clock Clock) connect.ServerInterceptor {
	return func(next connect.ServerFunc) connect.ServerFunc {
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			start := clock.Now()
			err := next(ctx, spec, stream)
			attrs := []any{
				"procedure", spec.Procedure,
				"code", codeName(err),
				"duration_ms", clock.Now().Sub(start).Milliseconds(),
			}
			if reason := errorReason(err); reason != "" {
				attrs = append(attrs, "reason", reason)
			}
			if name, version := ClientOf(ctx); name != "" {
				attrs = append(attrs, "client", name+"/"+version)
			}
			level := slog.LevelInfo
			if serverFault(err) {
				level = slog.LevelError
				if connect.CodeOf(err) == connect.CodeUnavailable {
					level = slog.LevelWarn
				}
				attrs = append(attrs, "error", errorWithCause(err))
			}
			log.Log(ctx, level, "rpc_request_handled", attrs...)
			return err
		}
	}
}

func codeName(err error) string {
	if err == nil {
		return "ok"
	}
	return connect.CodeOf(err).String()
}

func errorWithCause(err error) string {
	if cause := errors.Unwrap(err); cause != nil {
		return err.Error() + ": " + cause.Error()
	}
	return err.Error()
}

var serverFaultCodes = []connect.Code{connect.CodeUnknown, connect.CodeInternal, connect.CodeDataLoss, connect.CodeUnavailable}

func serverFault(err error) bool {
	return err != nil && slices.Contains(serverFaultCodes, connect.CodeOf(err))
}
