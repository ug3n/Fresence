package platform

import (
	"context"
	"errors"
	"fmt"

	"connectrpc.com/connect/v2"
)

var ErrSessionEnded = errors.New("session ended")

// SessionDevices is the part of identity.DeviceDirectory a write needs.
type SessionDevices interface {
	DeviceActive(ctx context.Context, account, device []byte) (chainSeq uint64, active bool, err error)
}

// CheckSession returns ErrSessionEnded when the account was erased or closed, or the device revoked, after the
// call was authenticated. It runs inside the transaction of the write and holds all three off until commit,
// so call it before the write takes any lock of its own.
func CheckSession(ctx context.Context, devices SessionDevices, account, device []byte) error {
	if _, ok := txFrom(ctx); !ok {
		return ErrNoTx
	}
	_, active, err := devices.DeviceActive(ctx, account, device)
	if err != nil {
		return fmt.Errorf("check session: %w", err)
	}
	if !active {
		return ErrSessionEnded
	}
	return nil
}

// InvalidCredentials is the answer to a token that does not or no longer does stand for a session.
func InvalidCredentials() *connect.Error {
	return connect.NewError(connect.CodeUnauthenticated, "invalid credentials")
}
