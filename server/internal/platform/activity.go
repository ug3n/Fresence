package platform

import (
	"context"
	"time"

	"connectrpc.com/connect/v2"
)

const defaultStreamSeenEvery = time.Minute

// CallObserver is told about the authenticated calls of accounts. Seen runs when a call starts and, for a
// stream, again every interval while it stays open, so a stream held across a UTC midnight counts for the new
// day; Succeeded runs after a call that returned no error, with the request message the handler received.
type CallObserver interface {
	Seen(principal Principal)
	Succeeded(principal Principal, request any)
}

type keptRequest struct {
	connect.ServerStream
	request any
}

func (k *keptRequest) Receive(msg any) error {
	err := k.ServerStream.Receive(msg)
	if err == nil {
		k.request = msg
	}
	return err
}

// ObserveCalls reports authenticated calls to observer; it must sit after AccessInterceptor in the chain.
// A nil observer passes every call through. A zero streamSeenEvery is a minute.
func ObserveCalls(observer CallObserver, streamSeenEvery time.Duration) connect.ServerInterceptor {
	if streamSeenEvery <= 0 {
		streamSeenEvery = defaultStreamSeenEvery
	}
	return func(next connect.ServerFunc) connect.ServerFunc {
		if observer == nil {
			return next
		}
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			principal, ok := PrincipalFrom(ctx)
			if !ok {
				return next(ctx, spec, stream)
			}
			observer.Seen(principal)
			if spec.StreamType != connect.StreamTypeUnary {
				stop := keepSeen(observer, principal, streamSeenEvery)
				defer stop()
			}
			kept := &keptRequest{ServerStream: stream}
			err := next(ctx, spec, kept)
			if err == nil {
				observer.Succeeded(principal, kept.request)
			}
			return err
		}
	}
}

func keepSeen(observer CallObserver, principal Principal, every time.Duration) (stop func()) {
	done := make(chan struct{})
	go func() {
		ticker := time.NewTicker(every)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				observer.Seen(principal)
			}
		}
	}()
	return func() { close(done) }
}
