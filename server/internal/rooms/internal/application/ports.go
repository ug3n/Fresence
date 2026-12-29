package application

import (
	"context"
	"time"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

type Head struct {
	ID       []byte
	Epoch    uint64
	HeadSeq  uint64
	LastTime time.Time
	// ExpiredSeq is filled by Head only.
	ExpiredSeq uint64
	// Log and ChargedTo are filled by LockGroup only.
	Log       domain.LogUsage
	ChargedTo []byte
}

type Entry struct {
	Seq     uint64
	Epoch   uint64
	Kind    domain.Kind
	Message []byte
	At      time.Time
}

// CommitEntry is the commit that moved a group out of an epoch.
type CommitEntry struct {
	Seq     uint64
	Sender  []byte
	Message []byte
}

// WelcomeLoad is what a device holds unacked: all Welcomes, their bytes, those of one sender account and
// those of all strangers.
type WelcomeLoad struct {
	Total         int64
	Bytes         int64
	FromSender    int64
	FromStrangers int64
	StrangerBytes int64
}

// LogShare is the bytes one account answers for, the logs of the rooms it created and of its account group and the
// pending Welcomes it sent, next to the Total of all accounts.
type LogShare struct {
	Logs     int64
	Welcomes int64
	Total    int64
}

type PendingWelcome struct {
	ID     uint64
	Group  []byte
	KeyRef []byte
	Bytes  []byte
}

type JoinRequest struct {
	Group, Invite, Request, JoinerAccount, JoinerKey, MAC []byte
	CopyBroken                                            bool
}

type JoinRefusal struct {
	Group, Request []byte
}

type InviteID struct {
	Group, Invite []byte
}

type Invite struct {
	Account, Device []byte
	Expires         time.Time
}

type GroupStore interface {
	// LockAccount serializes the writes of one account that its caps count until the transaction ends.
	LockAccount(ctx context.Context, account []byte) error
	InsertGroup(ctx context.Context, id, chargedTo []byte, now time.Time) error
	ReserveAccountGroup(ctx context.Context, group, account []byte) error
	// AccountGroupOwner is the account the group id is reserved for; false for an id that is nobody's account group.
	AccountGroupOwner(ctx context.Context, group []byte) ([]byte, bool, error)
	// LockGroup takes the row lock that orders every write to one group.
	LockGroup(ctx context.Context, id []byte) (Head, error)
	Head(ctx context.Context, id []byte) (Head, error)
	// AppendMessage stores an empty slot as none.
	AppendMessage(ctx context.Context, id []byte, seq, epoch uint64, kind domain.Kind, sender, msg, slot []byte, now time.Time) error
	// DropSlot removes the entry the device holds in the slot and returns its size; false when there is none.
	DropSlot(ctx context.Context, id, sender, slot []byte) (uint64, bool, error)
	AppendCommit(ctx context.Context, id []byte, seq, epoch uint64, sender, msg []byte, now time.Time) error
	// CountRooms leaves account groups out: an account group is not a room.
	CountRooms(ctx context.Context) (int64, error)
	// CountCreatedSince counts the rooms the account created after since, left ones too.
	CountCreatedSince(ctx context.Context, account []byte, since time.Time) (int64, error)
	// RoomCreator is false for an account group and for an unknown id.
	RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error)
}

// Backlog tells whether the events that wait for the bus span more than limit rows.
type Backlog interface {
	Over(ctx context.Context, limit int64) bool
}

// HoldAnswer charges the caller for the payload bytes of an answer, before they are loaded, or refuses it.
type HoldAnswer func(ctx context.Context, bytes int) error

type LogStore interface {
	// LogPageBytes is the payload bytes of what LogAfter returns, read without the payloads.
	LogPageBytes(ctx context.Context, id []byte, after uint64, limit, maxBytes int) (int, error)
	LogAfter(ctx context.Context, id []byte, after uint64, limit, maxBytes int) ([]Entry, error)
	CountProposals(ctx context.Context, id []byte, epoch uint64, device []byte) (int64, error)
	// HasMessageOfOthersAfter tells whether a device other than the given one has an application message above after.
	HasMessageOfOthersAfter(ctx context.Context, id []byte, after uint64, device []byte) (bool, error)
	// CommitAt is the commit stored at the epoch; false when the log holds none.
	CommitAt(ctx context.Context, id []byte, epoch uint64) (CommitEntry, bool, error)
	// DeviceLogBytes is what the entries of one sender device hold in the group.
	DeviceLogBytes(ctx context.Context, id, device []byte) (uint64, error)
	AccountLogShare(ctx context.Context, account []byte) (LogShare, error)
	// TotalLogBytes is what the logs of all groups and the pending Welcomes hold, without the writes still open.
	TotalLogBytes(ctx context.Context) (uint64, error)
	ExpireLog(ctx context.Context, before time.Time, chunk int32) (int64, error)
}

type RouteStore interface {
	SetRoute(ctx context.Context, group []byte, d domain.Device, state domain.RouteState, removedSeq uint64) error
	RouteOf(ctx context.Context, group []byte, d domain.Device) (domain.RouteState, bool, error)
	DeleteRoute(ctx context.Context, group []byte, d domain.Device) error
	// ConfirmRoute makes a pending device a member; false when the device is in another state.
	ConfirmRoute(ctx context.Context, group []byte, d domain.Device) (bool, error)
	DeletePendingRoute(ctx context.Context, group []byte, d domain.Device) error
	RemoveAccountRoutes(ctx context.Context, group, account []byte, removedSeq uint64) error
	// RemovedSeq is the last log seq at which a device of the account was removed by another account or by LeaveGroup,
	// 0 if none.
	RemovedSeq(ctx context.Context, group, account []byte) (uint64, error)
	// DeviceRemovedSeq is the log seq at which the device was removed, false if it is not a removed route.
	DeviceRemovedSeq(ctx context.Context, group []byte, d domain.Device) (uint64, bool, error)
	// EverAdded reports whether the account has a route in the group, in any state.
	EverAdded(ctx context.Context, group, account []byte) (bool, error)
	// RoomsOf lists every group the account has a route in, in any state; ActiveRoomsOf only those it is a confirmed member of.
	RoomsOf(ctx context.Context, account []byte) ([]Head, error)
	ActiveRoomsOf(ctx context.Context, account []byte) ([]Head, error)
	CountActiveRooms(ctx context.Context, account, except []byte) (int, error)
	DeleteAccountRoutes(ctx context.Context, account []byte) error
	ActiveAccounts(ctx context.Context, group []byte) ([][]byte, error)
	Peers(ctx context.Context, account []byte) ([][]byte, error)
	IsActive(ctx context.Context, group, account []byte) (bool, error)
	SharesGroup(ctx context.Context, a, b []byte) (bool, error)
}

type WelcomeStore interface {
	// A writer of Welcomes holds LockRecipients from before it reads whether the recipients are active until its
	// transaction ends; the cleanup of a lost recipient calls AwaitRecipientWriters, so it sees every Welcome
	// stored for a device read as active. It holds nothing afterwards: a later writer reads the device as lost.
	LockRecipients(ctx context.Context) error
	AwaitRecipientWriters(ctx context.Context) error
	DeleteAccountWelcomes(ctx context.Context, account []byte) error
	// SharingRoom is keyed by account: those of the devices that share a confirmed room with it.
	SharingRoom(ctx context.Context, account []byte, with []domain.Device) (map[string]bool, error)
	// AskedToJoin is keyed by account and device id: those of the devices with a pending join request in the group.
	AskedToJoin(ctx context.Context, group []byte, devices []domain.Device) (map[string]bool, error)
	AddWelcome(ctx context.Context, group, sender []byte, w domain.Welcome, now time.Time) error
	// WelcomeLoads is keyed by account and device id; a device with nothing pending is left out.
	WelcomeLoads(ctx context.Context, to []domain.Device, sender []byte) (map[string]WelcomeLoad, error)
	// WelcomeSizes names the pending Welcomes of the device and their payload bytes, read without the payloads.
	WelcomeSizes(ctx context.Context, to domain.Device) (ids []uint64, bytes int, err error)
	// Welcomes are those of the ids that are still pending.
	Welcomes(ctx context.Context, to domain.Device, ids []uint64) ([]PendingWelcome, error)
	// PendingGroups names the group of each of the ids that is a pending Welcome of the device, without the payloads.
	PendingGroups(ctx context.Context, to domain.Device, ids []uint64) ([]PendingWelcome, error)
	// Ack deletes the device's own Welcomes and returns the group of each.
	Ack(ctx context.Context, to domain.Device, ids []uint64) ([][]byte, error)
	ExpireWelcomes(ctx context.Context, before time.Time, chunk int32) (int64, error)
}

type InviteStore interface {
	// InsertInvite and InsertRequest return false when the id is taken and nothing was written.
	InsertInvite(ctx context.Context, group, id []byte, owner domain.Device, expires, now time.Time) (bool, error)
	CountLiveInvites(ctx context.Context, owner domain.Device, now time.Time) (int64, error)
	// LockInvite returns false for a missing invite.
	LockInvite(ctx context.Context, group, id []byte) (Invite, bool, error)
	DeleteInvite(ctx context.Context, group, id []byte) error
	// LockInvitesOf takes every device of the account when owner names none.
	LockInvitesOf(ctx context.Context, owner domain.Device) ([]InviteID, error)
	// DeleteAccountJoins deletes the requests of the joiner and the refusals that wait for it.
	DeleteAccountJoins(ctx context.Context, joiner []byte) error
	DropRequestsOf(ctx context.Context, group []byte, joiner domain.Device) error
	CountRequests(ctx context.Context, group, invite, account []byte) (total, ofAccount int64, err error)
	HoldsRequest(ctx context.Context, r JoinRequest) (bool, error)
	InsertRequest(ctx context.Context, r JoinRequest, now time.Time) (bool, error)
	Requests(ctx context.Context, owner domain.Device, now time.Time) ([]JoinRequest, error)
	// RefuseRequest and RefuseRequestsOfInvite move requests to refusals and return the joiner account of each.
	RefuseRequest(ctx context.Context, group, invite, request []byte, now time.Time) ([][]byte, error)
	RefuseRequestsOfInvite(ctx context.Context, group, invite []byte, now time.Time) ([][]byte, error)
	DropRefusal(ctx context.Context, group []byte, joiner domain.Device) error
	Refusals(ctx context.Context, joiner domain.Device) ([]JoinRefusal, error)
	ExpireRefusals(ctx context.Context, before time.Time, chunk int32) (int64, error)
	ExpireRequests(ctx context.Context, before time.Time, chunk int32) (int64, error)
	// LockExpiredInvites passes over the invites another transaction holds.
	LockExpiredInvites(ctx context.Context, now time.Time, chunk int32) ([]InviteID, error)
}

// Devices tells whether a device is in the chain of an open account.
type Devices interface {
	DeviceActive(ctx context.Context, account, device []byte) (chainSeq uint64, active bool, err error)
	DeviceActiveUnlocked(ctx context.Context, account, device []byte) (active bool, err error)
	ActiveOwnersUnlocked(ctx context.Context, devices [][]byte) (map[string][]byte, error)
}

type Store interface {
	GroupStore
	LogStore
	RouteStore
	WelcomeStore
	InviteStore
}
