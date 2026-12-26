package application

import (
	"context"
	"errors"
	"time"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Principal is the authenticated device of a call.
type Principal struct {
	Account []byte
	Device  []byte
	// Expires is when the session ends.
	Expires time.Time
}

type Devices interface {
	DeviceActive(ctx context.Context, account, device []byte) (chainSeq uint64, active bool, err error)
}

type Rooms interface {
	RoomIDs(ctx context.Context, account []byte) ([][]byte, error)
	Members(ctx context.Context, room []byte) ([][]byte, error)
	Peers(ctx context.Context, account []byte) ([][]byte, error)
	IsMember(ctx context.Context, room, account []byte) (bool, error)
	SharesRoom(ctx context.Context, a, b []byte) (bool, error)
}

type LastSeenStore interface {
	TouchLastSeen(ctx context.Context, account []byte, at time.Time) error
	LastSeen(ctx context.Context, accounts [][]byte) (map[string]time.Time, error)
	// DeleteLastSeen drops the last seen of the account and of each of its devices.
	DeleteLastSeen(ctx context.Context, account []byte) error
	TouchDeviceLastSeen(ctx context.Context, account, device []byte, at time.Time) error
	DevicesLastSeen(ctx context.Context, account []byte) (map[string]time.Time, error)
	DeleteDeviceLastSeen(ctx context.Context, account, device []byte) error
}

type Store interface {
	LastSeenStore
	PushStore
}

// PushTarget is where a device is woken: the provider's name and the token it issued.
type PushTarget struct {
	Account, Device []byte
	Provider, Token string
}

type PushDevice struct{ Account, Device []byte }

// ClaimedPush is one push that was counted against the cap of its device.
type ClaimedPush struct {
	Device []byte
	Token  string
}

// PushStore keeps the push counters of a device for as long as the device may come back: only DeletePushTarget and
// DeleteAccountPushTargets drop them, everything else only forgets the token.
type PushStore interface {
	// SetPushTarget replaces the device's target and takes the token from any other device that holds it.
	SetPushTarget(ctx context.Context, target PushTarget, now time.Time) error
	ForgetPushToken(ctx context.Context, device []byte) error
	// ForgetPushTokenIf forgets the device's token only if it still is token.
	ForgetPushTokenIf(ctx context.Context, device []byte, token string) error
	DeletePushTarget(ctx context.Context, device []byte) error
	DeleteAccountPushTargets(ctx context.Context, account []byte) error
	// PushDevices lists the devices of the accounts that hold a token.
	PushDevices(ctx context.Context, accounts [][]byte) ([]PushDevice, error)
	// ClaimPushes counts a push to each of the devices and returns their tokens, leaving out a device that got one
	// less than 30 seconds ago or holds 30 pushes in its hour window. It is one statement that locks the rows in
	// device order, so the limit holds across replicas.
	ClaimPushes(ctx context.Context, devices [][]byte, now time.Time) ([]ClaimedPush, error)
}

// PushSender delivers an empty wake to a token at the push provider. gone reports that the provider no
// longer knows the token.
type PushSender interface {
	Push(ctx context.Context, token string) (gone bool, err error)
}

// ErrPushDisabled is what a sender without credentials answers.
var ErrPushDisabled = errors.New("push credentials are not configured")

var (
	ErrConflict          = errors.New("a concurrent publish of the same key won")
	ErrBusLost           = errors.New("the replica lost the bus")
	ErrServerStopping    = errors.New("the replica is stopping")
	ErrSlowConsumer      = errors.New("the client does not keep up with the stream")
	ErrAccessRevoked     = errors.New("the device or its account lost access")
	ErrSessionExpired    = errors.New("the session of the stream expired")
	ErrStreamReplaced    = errors.New("the device opened more streams than allowed")
	ErrInvalidPushTarget = errors.New("the push target is malformed")
	ErrSilent            = errors.New("the client stopped calling")
)

// RateLimitedError carries the reason of a rate limit and how long the caller waits before trying again.
type RateLimitedError struct {
	Reason     errorsv1.ErrorReason
	RetryAfter time.Duration
}

func (e RateLimitedError) Error() string {
	return platform.WireReason(e.Reason) + ", retry in " + e.RetryAfter.String()
}

type ChainHeads interface {
	ChainHeads(ctx context.Context, accounts [][]byte) (map[string]uint64, error)
}

// Wire is core NATS: subjects that carry live notices between replicas.
type Wire interface {
	// Subscribe takes no round trip: the subscription is live once a Flush called after it has returned.
	Subscribe(subject string, fn func(ctx context.Context, subject string, data []byte)) (cancel func(), err error)
	Flush() error
	Publish(ctx context.Context, subject string, data []byte) error
	OnLost(fn func())
}

type PresenceState struct{ Present bool }

// PresenceKey is a key as the bucket holds it now. Writer names the replica whose stream wrote it last and
// Own says that it is this one.
type PresenceKey struct {
	State    PresenceState
	Revision uint64
	Writer   []byte
	Own      bool
}

type PresenceStore interface {
	// LastRevision is the newest revision the bucket has given out, also once its keys are gone.
	LastRevision(ctx context.Context) (uint64, error)
	// Read returns the key from the bucket, false when there is none.
	Read(ctx context.Context, account, device []byte) (PresenceKey, bool, error)
	// Change rewrites the state of a key that was read and keeps its writer, so it never creates a key; it
	// fails with ErrConflict if the key was written or deleted since.
	Change(ctx context.Context, account, device []byte, st PresenceState, was PresenceKey) (uint64, error)
	Put(ctx context.Context, account, device []byte, st PresenceState) (revision uint64, err error)
	// Refresh rewrites the key only if it is still at revision, so a refresh never undoes a change made
	// meanwhile through another replica; it fails with ErrConflict otherwise.
	Refresh(ctx context.Context, account, device []byte, st PresenceState, revision uint64) (uint64, error)
	// Delete drops the key only if it is still at revision; it fails with ErrConflict otherwise.
	Delete(ctx context.Context, account, device []byte, revision uint64) error
	// Watch reports every put and delete of presence keys, the current ones first; a nil state is a delete.
	// replayedAt is when a current key was last written, zero for changes made after the watch started.
	Watch(ctx context.Context, fn func(account, device []byte, st *PresenceState, revision uint64, replayedAt time.Time)) error
}
