package application

import (
	"context"
	"errors"
	"time"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

var (
	ErrAccountNotFound = errors.New("account not found")
	ErrAccountExists   = errors.New("account already exists")
	ErrAccountErased   = errors.New("account was erased")
	ErrAccountClosed   = errors.New("account is closed")
	ErrInvalidProof    = errors.New("sign-in proof rejected")

	ErrKeyPackageInvalid    = errors.New("key package batch is empty, too big or holds an empty or too large KeyPackage")
	ErrKeyPackageQuota      = errors.New("key package stock of the device or share of the account is full")
	ErrClaimTooWide         = errors.New("claim names too many devices")
	ErrProvisionChannelID   = errors.New("provision channel id is not 16 bytes")
	ErrProvisionTooLarge    = errors.New("provision message is empty or too large")
	ErrProvisionChannelFull = errors.New("provision channel holds its messages already")
)

// ProvisionRateLimitedError says the network used the provisioning relay faster than allowed, or the relay is
// full, and how long to wait.
type ProvisionRateLimitedError struct{ RetryAfter time.Duration }

func (e ProvisionRateLimitedError) Error() string {
	return "provisioning limit reached, retry in " + e.RetryAfter.String()
}

// ClaimRateLimitedError says the device, or the claimer account on one target device, claimed KeyPackages faster than allowed and how long to wait.
type ClaimRateLimitedError struct{ RetryAfter time.Duration }

func (e ClaimRateLimitedError) Error() string {
	return "key package claim limit reached, retry in " + e.RetryAfter.String()
}

// KeyPackageRateLimitedError says the account published and deleted KeyPackages faster than allowed and how long to wait.
type KeyPackageRateLimitedError struct{ RetryAfter time.Duration }

func (e KeyPackageRateLimitedError) Error() string {
	return "key package write limit reached, retry in " + e.RetryAfter.String()
}

// RegistrationRateLimitedError says the network created its share of accounts in the window and when the
// next one may register.
type RegistrationRateLimitedError struct{ RetryAfter time.Duration }

func (e RegistrationRateLimitedError) Error() string {
	return "registration limit reached for the network, retry in " + e.RetryAfter.String()
}

// SignInRateLimitedError says the network asked for nonces or sessions faster than allowed and how long to wait.
type SignInRateLimitedError struct{ RetryAfter time.Duration }

func (e SignInRateLimitedError) Error() string {
	return "sign-in limit reached for the network, retry in " + e.RetryAfter.String()
}

// AppendRateLimitedError says the network sent chain links faster than allowed and how long to wait.
type AppendRateLimitedError struct{ RetryAfter time.Duration }

func (e AppendRateLimitedError) Error() string {
	return "chain append limit reached for the network, retry in " + e.RetryAfter.String()
}

// ChainReadRateLimitedError says the network read chains faster than allowed and how long to wait.
type ChainReadRateLimitedError struct{ RetryAfter time.Duration }

func (e ChainReadRateLimitedError) Error() string {
	return "chain read limit reached for the network, retry in " + e.RetryAfter.String()
}

var (
	ErrProofRequired = errors.New("registration proof required")
	ErrProofInvalid  = errors.New("registration proof invalid")
)

// IntegrityUnavailableError says the attestation service could not decide and when to try again; the client
// may send a proof of work instead.
type IntegrityUnavailableError struct{ RetryAfter time.Duration }

func (e IntegrityUnavailableError) Error() string {
	return "integrity verification unavailable, retry in " + e.RetryAfter.String()
}

// IntegrityVerifier checks an attestation token that must cover hash, the registration hash of the genesis.
// It returns nil, an error wrapping ErrProofInvalid, or an IntegrityUnavailableError; any other error is a
// server fault.
type IntegrityVerifier interface {
	Verify(ctx context.Context, token, hash []byte, now time.Time) error
}

// DisabledIntegrity is the verifier of a server that has none: every token is invalid.
type DisabledIntegrity struct{}

func (DisabledIntegrity) Verify(context.Context, []byte, []byte, time.Time) error {
	return ErrProofInvalid
}

type ProofMode string

const (
	ModeOff      ProofMode = "off"
	ModeOptional ProofMode = "optional"
	ModeRequired ProofMode = "required"
)

// ProofKind is what a registration proved, and the value of identity.accounts.registered_with. The column
// also holds "legacy" for accounts that predate proofs.
type ProofKind string

const (
	KindNone      ProofKind = "none"
	KindPow       ProofKind = "pow"
	KindIntegrity ProofKind = "integrity"
)

// PowParams is the Argon2id cost and the leading zero bits a solution needs.
type PowParams struct {
	Bits        uint32
	MemoryKiB   uint32
	Iterations  uint32
	Parallelism uint32
}

type RegistrationSettings struct {
	Mode           ProofMode
	Key            []byte
	IntegrityLimit int
	Pow            PowParams
}

type Settings struct {
	Origin            string
	RegistrationLimit int
	Registration      RegistrationSettings
}

// AccountState is the stored projection of a chain: its head seq and whether it ended in Close.
type AccountState struct {
	Head   uint64
	Closed bool
}

type Chains interface {
	// CreateAccount fails with ErrAccountExists, or ErrAccountErased when the id belonged to an erased account.
	CreateAccount(ctx context.Context, id []byte, registeredWith string, now time.Time) error
	// LockAccount takes the row lock that serializes appends to one chain.
	LockAccount(ctx context.Context, id []byte) error
	// LockAccountShared waits for a pending append, holds one off until the transaction ends and returns
	// the stored head and closed flag of the account.
	LockAccountShared(ctx context.Context, id []byte) (AccountState, error)
	// DeviceLive reports whether the device is in the account's chain and not revoked.
	DeviceLive(ctx context.Context, account, device []byte) (bool, error)
	// DeviceActive reports DeviceLive in an account neither closed nor erased, in one read without a lock.
	DeviceActive(ctx context.Context, account, device []byte) (bool, error)
	// ActiveOwners is DeviceActive for many devices: the account of each active one, keyed by the device id.
	ActiveOwners(ctx context.Context, devices [][]byte) (map[string][]byte, error)
	// Heads returns the chain head of each existing account, keyed by the account id as a string.
	Heads(ctx context.Context, ids [][]byte) (map[string]uint64, error)
	// MarkRevoked and MarkClosed keep the projection of the chain that DeviceLive and LockAccountShared read.
	MarkRevoked(ctx context.Context, account, device []byte) error
	MarkClosed(ctx context.Context, id []byte) error
	// ChainErased reports whether the account was erased; ErrAccountNotFound for an id never registered.
	ChainErased(ctx context.Context, id []byte) (bool, error)
	// Links returns the links with a seq above after; -1 returns all.
	Links(ctx context.Context, id []byte, after int64) ([]chain.SignedLink, error)
	// AddLink stores the link and moves the account's head to its seq.
	AddLink(ctx context.Context, id []byte, seq uint64, link chain.SignedLink) error
	// EraseAccount marks the account erased and keeps its id; false when it is unknown or already erased.
	EraseAccount(ctx context.Context, id []byte, now time.Time) (bool, error)
	// ClaimDevice records the account as the owner of a device key unless another account owns it already,
	// and returns the owner; a key stays owned after its device is revoked.
	ClaimDevice(ctx context.Context, device, account []byte) (owner []byte, err error)
	// DeviceOwner returns the account that claimed the device key, revoked or not; found is false for a
	// key no account holds.
	DeviceOwner(ctx context.Context, device []byte) (owner []byte, found bool, err error)
	DeleteDeviceOwners(ctx context.Context, account []byte) error
}

type SessionStore interface {
	AddNonce(ctx context.Context, nonce []byte, expires time.Time) error
	ConsumeNonce(ctx context.Context, nonce []byte, now time.Time) (bool, error)
	// LockSessions holds off other sign-ins of the device until the transaction ends.
	LockSessions(ctx context.Context, device []byte) error
	TrimDeviceSessions(ctx context.Context, account, device []byte, keep int32) error
	AddSession(ctx context.Context, tokenHash, account, device []byte, expires time.Time, client Client) error
	Session(ctx context.Context, tokenHash []byte, now time.Time) (account, device []byte, expires time.Time, found bool, err error)
	DeleteDeviceSessions(ctx context.Context, account, device []byte) error
	DeleteAccountSessions(ctx context.Context, account []byte) error
	DeleteExpired(ctx context.Context, now time.Time) (nonces, sessions int64, err error)
}

// KeyPackageUsage counts the live devices of an account and the bytes of one-use KeyPackages it and all
// accounts hold.
type KeyPackageUsage struct {
	Devices      int64
	AccountBytes int64
	TotalBytes   int64
}

type KeyPackageStore interface {
	// LockKeyPackages serializes the publishes of one device until the transaction ends.
	LockKeyPackages(ctx context.Context, device []byte) error
	AddKeyPackages(ctx context.Context, account, device []byte, keyPackages [][]byte, now time.Time) error
	// KeyPackageUsage locks nothing; after a write of KeyPackages in the same transaction its total is exact.
	KeyPackageUsage(ctx context.Context, account []byte) (KeyPackageUsage, error)
	CountKeyPackages(ctx context.Context, account, device []byte) (int, error)
	// TakeKeyPackage removes and returns the oldest KeyPackage of the device created after since; found is
	// false when none is left.
	TakeKeyPackage(ctx context.Context, account, device []byte, since time.Time) (keyPackage []byte, found bool, err error)
	// SetLastResortKeyPackage stores the device's only last-resort KeyPackage, replacing the previous one.
	SetLastResortKeyPackage(ctx context.Context, account, device, keyPackage []byte, now time.Time) error
	LastResortKeyPackage(ctx context.Context, account, device []byte) (keyPackage []byte, found bool, err error)
	// DeleteDeviceKeyPackages removes the device's one-use and last-resort KeyPackages.
	DeleteDeviceKeyPackages(ctx context.Context, account, device []byte) error
	DeleteDeviceKeyPackagesBefore(ctx context.Context, account, device []byte, before time.Time) (int64, error)
	DeleteAccountKeyPackages(ctx context.Context, account []byte) error
	DeleteKeyPackagesBefore(ctx context.Context, before time.Time, chunk int) (int64, error)
}

// ProvisionChannelState describes the live messages of a channel; Found is false for a channel with none.
type ProvisionChannelState struct {
	Found    bool
	Messages int
	LastSeq  int
	Expires  time.Time
}

// ProvisionMessage is one sealed message of a provisioning channel.
type ProvisionMessage struct {
	Seq     int
	Message []byte
}

type ProvisionStore interface {
	// LockChannel serializes writers of one channel until the transaction ends.
	LockChannel(ctx context.Context, channel []byte) error
	ProvisionState(ctx context.Context, channel []byte) (ProvisionChannelState, error)
	DeleteProvisionChannel(ctx context.Context, channel []byte) error
	AddProvisionMessage(ctx context.Context, channel []byte, seq int, message []byte, expires time.Time) error
	ProvisionMessages(ctx context.Context, channel []byte, after int, now time.Time) ([]ProvisionMessage, error)
	DeleteExpiredProvision(ctx context.Context, now time.Time) (int64, error)
	// ProvisionUsage locks nothing; after a write of messages in the same transaction it is exact.
	ProvisionUsage(ctx context.Context) (int64, error)
}

type RegistrationStore interface {
	LockNetwork(ctx context.Context, network string) error
	// BlockingRegistration returns the time of the limit-th newest registration of the kind on the network after since,
	// the one whose expiry lets the next account in; ok is false while the network is under the limit.
	BlockingRegistration(ctx context.Context, network, kind string, since time.Time, limit int) (at time.Time, ok bool, err error)
	AddRegistration(ctx context.Context, network, kind string, account []byte, at time.Time) error
	DeleteRegistrationsBefore(ctx context.Context, before time.Time) (int64, error)
}

type TierStore interface {
	// MarkLinked sets linked_at on the accounts that have none and returns how many it set.
	MarkLinked(ctx context.Context, accounts [][]byte, now time.Time) (int64, error)
	// AccountLinked is false for an unknown or erased account.
	AccountLinked(ctx context.Context, id []byte) (bool, error)
}

// Client is the platform and app version a device named when it signed in; both are empty without a header.
type Client struct {
	Platform string
	Version  string
}

type CensusStore interface {
	CountAccounts(ctx context.Context) (int64, error)
	// CountActiveDevices counts devices with a live session at now, each under its latest session's client.
	CountActiveDevices(ctx context.Context, now time.Time) ([]platform.ClientCount, error)
}

type Store interface {
	CensusStore
	Chains
	SessionStore
	KeyPackageStore
	ProvisionStore
	RegistrationStore
	TierStore
}
