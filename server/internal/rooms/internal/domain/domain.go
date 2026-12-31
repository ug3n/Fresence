package domain

import (
	"crypto/sha256"
	"crypto/subtle"
	"errors"
	"time"

	"github.com/ug3n/Fresence/protocol/go/mls"
)

const (
	AccountGroupPrefix = "fresence/account-group"
	GroupIDSize        = 32
	AccountIDSize      = 32
	DeviceIDSize       = 32
	InviteIDSize       = 16
	RequestIDSize      = 16
	KeyRefMaxSize      = 64

	MaxCommitBytes           = 320 << 10
	MaxMessageBytes          = 320 << 10
	MaxWelcomeBytes          = 320 << 10
	MaxAccountGroupLogEvents = 2000
	MaxAccountGroupLogBytes  = 16 << 20
	MaxPendingWelcomes       = 64
	MaxPendingPerSender      = 8
	MaxPendingWelcomeBytes   = 8 << 20
	// All strangers together get a quarter of what may wait for a device, so that they cannot keep it out of the rooms
	// of its friends.
	MaxStrangerWelcomes     = MaxPendingWelcomes / 4
	MaxStrangerWelcomeBytes = MaxPendingWelcomeBytes / 4
	// MaxSenderWelcomeBytes bounds what one account has waiting in all recipients together.
	MaxSenderWelcomeBytes = 64 << 20
	MaxRoomsCreatedPerDay = 50
	// MaxActiveRooms stops a join by invite. Open join requests of an account have no bound, so a confirmed Welcome
	// gets MaxActiveRoomsOverrun above it for those sent while there was room.
	MaxActiveRooms        = 500
	MaxActiveRoomsOverrun = 50
	MaxProposalsPerEpoch  = 10
	MaxLiveInvites        = 20
	MaxRequestsPerInvite  = 100
	MaxRequestsPerAccount = 10
	MaxInviteLifetime     = 30 * 24 * time.Hour
	MinCommitGap          = time.Second
	LogRetention          = 90 * 24 * time.Hour
	SweepChunk            = 500
	LogPageSize           = 100
	LogPageBytes          = 4 << 20
	SlotSize              = 16
	// The log caps count live entries: a write with a slot replaces the previous one, so a room does not grow with
	// its publishing rate.
	MaxGroupLogEvents        = 20_000
	MaxGroupLogBytes         = 64 << 20
	MaxDeviceLogBytes        = 8 << 20
	CommitReserveEvents      = 1000
	CommitReserveBytes       = 4 << 20
	MessagesPerSecond        = 20
	MessageBurst             = 100
	AccountMessagesPerSecond = 40
	// A first burst of every device an account may have (MaxDevices of identity).
	AccountMessageBurst = 10 * MessageBurst
	// MaxOutboxSpan bounds the disk a refusing event stream can fill, about 0.5 GB.
	MaxOutboxSpan           = 2_000_000
	OutboxFullRetry         = 30 * time.Second
	SetupCallEvery          = 2 * time.Second
	SetupCallBurst          = 60
	CommitBurst             = 100
	MaxMetaDevicesPerCommit = 500
)

var (
	ErrMalformed       = errors.New("malformed request")
	ErrEpochMoved      = errors.New("the group epoch moved")
	ErrLogMoved        = errors.New("another device wrote after what the sender has read")
	ErrGroupNotFound   = errors.New("group not found")
	ErrGroupExists     = errors.New("group already exists")
	ErrTooLarge        = errors.New("payload too large")
	ErrCommitRate      = errors.New("commits come too fast")
	ErrRoomQuota       = errors.New("the account is in too many rooms or created too many today")
	ErrLogQuota        = errors.New("the room log is full")
	ErrAccountLogQuota = errors.New("the account log is full")
	ErrLogServerQuota  = errors.New("the server has no room left for logs")
	ErrWelcomeQuota    = errors.New("too many pending welcomes")
	ErrProposalQuota   = errors.New("too many proposals of the device in this epoch")
	ErrInviteQuota     = errors.New("too many live invites")
	ErrRequestQuota    = errors.New("too many join requests for the invite")
	ErrInviteNotFound  = errors.New("invite not found or expired")
	ErrWrongGroup      = errors.New("the message belongs to another group")
	ErrNotAccount      = errors.New("the joiner is not the caller")
	ErrRemoved         = errors.New("the device was removed from the group")
)

// RouteState is what the server believes of a device in a group. The commit's meta is a caller's claim: only the
// device's own acknowledgement of its Welcome makes it a member, and a removal by another account is not final.
type RouteState int16

const (
	RoutePending RouteState = iota
	RouteMember
	RouteRemoved
)

type Kind int16

const (
	KindApplication Kind = 1
	KindProposal    Kind = 2
	KindCommit      Kind = 3
)

type Device struct {
	Account []byte
	Device  []byte
}

func (d Device) Valid() bool {
	return len(d.Account) == AccountIDSize && len(d.Device) == DeviceIDSize
}

type Welcome struct {
	To     Device
	KeyRef []byte
	Bytes  []byte
	// Stranger is set when the Welcome is admitted.
	Stranger bool
}

type Meta struct {
	Added   []Device
	Removed []Device
}

// Entry is a checked message: its header agrees with the group and the call it was sent in.
type Entry struct {
	Kind  Kind
	Epoch uint64
}

// CheckMessage parses the framing header of an MLS message sent to group in a call; the DS reads nothing else.
func CheckMessage(group, msg []byte, call mls.Call) (Entry, error) {
	limit := MaxMessageBytes
	if call == mls.SendCommit {
		limit = MaxCommitBytes
	}
	if len(msg) > limit {
		return Entry{}, ErrTooLarge
	}
	h, err := mls.ParseHeader(msg, call)
	if err != nil {
		return Entry{}, errors.Join(ErrMalformed, err)
	}
	if string(h.GroupID) != string(group) {
		return Entry{}, ErrWrongGroup
	}
	return Entry{Kind: Kind(h.ContentType), Epoch: h.Epoch}, nil
}

// CheckSlot accepts no slot, or a slot on an application message: commits and proposals are never replaced.
func CheckSlot(slot []byte, kind Kind) error {
	if len(slot) == 0 || len(slot) == SlotSize && kind == KindApplication {
		return nil
	}
	return ErrMalformed
}

// CheckOptions refuses a slot or quiet where the message cannot have it.
func CheckOptions(slot []byte, quiet bool, kind Kind) error {
	if quiet && kind != KindApplication {
		return ErrMalformed
	}
	return CheckSlot(slot, kind)
}

// AccountGroupID is the SHA-256 of the account id under a fixed prefix, the same derivation as the client's
// accountGroupId.
func AccountGroupID(account []byte) []byte {
	derived := sha256.Sum256(append([]byte(AccountGroupPrefix), account...))
	return derived[:]
}

// IsAccountGroup reports whether group is the account group of the account.
func IsAccountGroup(group, account []byte) bool {
	return subtle.ConstantTimeCompare(group, AccountGroupID(account)) == 1
}

// ChargedAccount is what a new group of creator stores as the account that pays for its log. The account group stores
// none, because its id already names the account: its log counts against the same budget.
func ChargedAccount(group, creator []byte) []byte {
	if IsAccountGroup(group, creator) {
		return nil
	}
	return creator
}

// LogUsage is what a log holds, or the most it may hold.
type LogUsage struct {
	Events uint64
	Bytes  uint64
}

// Takes reports whether a log holding u may take one more entry of size bytes under limit.
func (u LogUsage) Takes(size int, limit LogUsage) bool {
	return u.Events < limit.Events && u.Bytes+uint64(max(size, 0)) <= limit.Bytes
}

func (u LogUsage) Plus(o LogUsage) LogUsage {
	return LogUsage{Events: u.Events + o.Events, Bytes: u.Bytes + o.Bytes}
}

// Minus stops at zero.
func (u LogUsage) Minus(o LogUsage) LogUsage {
	return LogUsage{Events: u.Events - min(u.Events, o.Events), Bytes: u.Bytes - min(u.Bytes, o.Bytes)}
}

// CheckWelcomes allows one Welcome per device: with CheckAddedHaveWelcomes this caps the Welcomes of a commit at
// MaxMetaDevicesPerCommit.
func CheckWelcomes(ws []Welcome) error {
	seen := make(map[string]bool, len(ws))
	for _, w := range ws {
		key := string(w.To.Account) + string(w.To.Device)
		switch {
		case !w.To.Valid() || len(w.KeyRef) == 0 || len(w.KeyRef) > KeyRefMaxSize || len(w.Bytes) == 0 || seen[key]:
			return ErrMalformed
		case len(w.Bytes) > MaxWelcomeBytes:
			return ErrTooLarge
		}
		seen[key] = true
	}
	return nil
}

func CheckMeta(m Meta) error {
	if len(m.Added)+len(m.Removed) > MaxMetaDevicesPerCommit {
		return ErrTooLarge
	}
	for _, d := range append(append([]Device{}, m.Added...), m.Removed...) {
		if !d.Valid() {
			return ErrMalformed
		}
	}
	return nil
}

// CheckAddedHaveWelcomes requires the devices a commit routes and the devices it sends Welcomes to to be the same set:
// an MLS Add always yields a Welcome, so a route without one is a non-member given write access.
func CheckAddedHaveWelcomes(m Meta, ws []Welcome) error {
	added := make(map[string]bool, len(m.Added))
	for _, d := range m.Added {
		added[string(d.Account)+string(d.Device)] = true
	}
	welcomed := make(map[string]bool, len(ws))
	for _, w := range ws {
		key := string(w.To.Account) + string(w.To.Device)
		if !added[key] {
			return ErrMalformed
		}
		welcomed[key] = true
	}
	if len(welcomed) != len(added) {
		return ErrMalformed
	}
	return nil
}

func CheckInvite(group, invite []byte, lifetime time.Duration) error {
	if len(group) != GroupIDSize || len(invite) != InviteIDSize || lifetime <= 0 || lifetime > MaxInviteLifetime {
		return ErrMalformed
	}
	return nil
}
