package identity

import (
	"context"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
)

// AccountEraser removes an account and its chain; the operator command uses it.
type AccountEraser interface {
	Erase(ctx context.Context, accountID []byte) error
}

// DeviceDirectory tells other contexts whether a device may act for an account. An unknown, erased or
// closed account has no active devices; chainSeq is the head of the account's chain.
type DeviceDirectory interface {
	DeviceActive(ctx context.Context, account, device []byte) (chainSeq uint64, active bool, err error)
	// DeviceActiveUnlocked is one read without a lock: the device may be revoked before the caller commits.
	DeviceActiveUnlocked(ctx context.Context, account, device []byte) (active bool, err error)
	// ActiveOwnersUnlocked returns, in one read without a lock, the account of each of the devices that is active,
	// keyed by the device id as a string.
	ActiveOwnersUnlocked(ctx context.Context, devices [][]byte) (map[string][]byte, error)
}

// ChainHeads reads the chain head of each account; an unknown account is left out of the result.
type ChainHeads interface {
	ChainHeads(ctx context.Context, accounts [][]byte) (map[string]uint64, error)
}

// IntegrityVerifier checks an attestation token that must cover hash, the registration hash of the genesis. It
// returns nil, an error wrapping ErrIntegrityInvalid, or an IntegrityUnavailableError. Without a provider every
// integrity proof is invalid and the server does not advertise the kind.
type IntegrityVerifier = application.IntegrityVerifier

type IntegrityUnavailableError = application.IntegrityUnavailableError

var ErrIntegrityInvalid = application.ErrProofInvalid

// Tuning changes the caps of identity in tests; supply a *Tuning to set it.
type Tuning = application.Tuning

// Rooms is what identity needs from rooms to link accounts that share a room; cmd wires rooms.Directory into
// it. Without it no account is ever linked.
type Rooms interface {
	Members(ctx context.Context, room []byte) ([][]byte, error)
}

// Census counts the accounts that were not erased.
type Census interface {
	Accounts(ctx context.Context) (int64, error)
}
