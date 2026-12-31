package application

import (
	"bytes"
	"cmp"
	"context"
	"fmt"
	"log/slog"
	"slices"
	"sync"
	"time"

	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/events"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// Rooms is the MLS Delivery Service: it orders, stores and forwards, and reads nothing of a message but its framing header.
type Rooms struct {
	store           Store
	devices         Devices
	holdAnswer      HoldAnswer
	tx              platform.TxManager
	outbox          platform.Outbox
	backlog         Backlog
	outboxCap       int64
	clock           platform.Clock
	messages        *platform.KeyedLimiter
	accountMessages *platform.KeyedLimiter
	setups          *platform.KeyedLimiter // CreateGroup, RegisterInvite and RequestJoin of a device
	commits         *platform.KeyedLimiter // SendCommit of a device, refused and resent ones included
	commitGap       time.Duration
	log             *slog.Logger
	tiers           *platform.TierGate
	cancel          context.CancelFunc
	done            sync.WaitGroup

	groupCap        domain.LogUsage
	accountGroupCap domain.LogUsage
	commitReserve   domain.LogUsage
	deviceBytes     uint64
	accountBytes    int64 // replaces the tier's MaxLogBytes; zero outside tests
	totalBytes      int64
	senderWelcomes  int64
}

type Settings struct {
	CommitGap time.Duration
	// TotalLogLimit is the bytes all logs together may hold; zero is no cap.
	TotalLogLimit int64
	Tuning        Tuning
}

// Tuning shrinks the log caps in tests; a zero field keeps the production value.
type Tuning struct {
	GroupLogEvents       uint64
	GroupLogBytes        uint64
	CommitReserveEvents  uint64
	CommitReserveBytes   uint64
	AccountGroupLogBytes uint64
	DeviceLogBytes       uint64
	AccountLogBytes      int64
	SenderWelcomeBytes   int64
	AccountMessageBurst  int
	OutboxCap            int64
}

func NewRooms(store Store, devices Devices, hold HoldAnswer, tx platform.TxManager, outbox platform.Outbox, backlog Backlog, clock platform.Clock, settings Settings, log *slog.Logger, tiers *platform.TierGate) *Rooms {
	limiter := platform.NewKeyedLimiter(clock, rate.Limit(domain.MessagesPerSecond), domain.MessageBurst)
	tuned := settings.Tuning
	gap := cmp.Or(settings.CommitGap, domain.MinCommitGap)
	return &Rooms{
		store: store, devices: devices, holdAnswer: hold, tx: tx, outbox: outbox, backlog: backlog, clock: clock, commitGap: gap, messages: limiter, log: log, tiers: tiers,
		accountMessages: platform.NewKeyedLimiter(clock, domain.AccountMessagesPerSecond, cmp.Or(tuned.AccountMessageBurst, domain.AccountMessageBurst)),
		outboxCap:       cmp.Or(tuned.OutboxCap, domain.MaxOutboxSpan),
		setups:          platform.NewKeyedLimiter(clock, rate.Every(domain.SetupCallEvery), domain.SetupCallBurst),
		commits:         platform.NewKeyedLimiter(clock, rate.Every(gap), domain.CommitBurst),
		groupCap: domain.LogUsage{
			Events: cmp.Or(tuned.GroupLogEvents, domain.MaxGroupLogEvents),
			Bytes:  cmp.Or(tuned.GroupLogBytes, domain.MaxGroupLogBytes),
		},
		accountGroupCap: domain.LogUsage{
			Events: domain.MaxAccountGroupLogEvents,
			Bytes:  cmp.Or(tuned.AccountGroupLogBytes, domain.MaxAccountGroupLogBytes),
		},
		commitReserve: domain.LogUsage{
			Events: cmp.Or(tuned.CommitReserveEvents, domain.CommitReserveEvents),
			Bytes:  cmp.Or(tuned.CommitReserveBytes, domain.CommitReserveBytes),
		},
		deviceBytes:  cmp.Or(tuned.DeviceLogBytes, domain.MaxDeviceLogBytes),
		accountBytes: tuned.AccountLogBytes,
		totalBytes:   max(settings.TotalLogLimit, 0),

		senderWelcomes: cmp.Or(tuned.SenderWelcomeBytes, domain.MaxSenderWelcomeBytes),
	}
}

type RateLimitedError struct {
	RetryAfter time.Duration
}

func (e RateLimitedError) Error() string {
	return "messages rate limited, retry in " + e.RetryAfter.String()
}

// maxRemovalCommitBytes bounds a commit that may pass the server cap because it removes a device.
const maxRemovalCommitBytes = 64 << 10

// checkTotalLog bounds a write that no account answers for by the cap of the server alone. It takes no lock: parallel
// writes may pass the cap by one each.
func (r *Rooms) checkTotalLog(ctx context.Context, size int) error {
	if r.totalBytes == 0 {
		return nil
	}
	held, err := r.store.TotalLogBytes(ctx)
	if err != nil {
		return fmt.Errorf("measure all logs: %w", err)
	}
	if int64(held)+int64(size) > r.totalBytes { //nolint:gosec // a sum of a bigint column
		return fmt.Errorf("all logs: %w", domain.ErrLogServerQuota)
	}
	return nil
}

// isSmallRemoval reports a small commit that adds nobody and removes a routed device; it passes a full server. The
// size bound holds back routes made up beforehand only to be removed one by one.
func (r *Rooms) isSmallRemoval(ctx context.Context, group []byte, size int, meta domain.Meta) (bool, error) {
	if len(meta.Added) > 0 || size > maxRemovalCommitBytes {
		return false, nil
	}
	for _, d := range meta.Removed {
		state, found, err := r.store.RouteOf(ctx, group, d)
		if err != nil {
			return false, fmt.Errorf("check removed device: %w", err)
		}
		if found && state != domain.RouteRemoved {
			return true, nil
		}
	}
	return false, nil
}

// lockedMember locks the group row and requires the calling device to be a confirmed member.
func (r *Rooms) lockedMember(ctx context.Context, caller domain.Device, group []byte) (Head, error) {
	head, err := r.store.LockGroup(ctx, group)
	if err != nil {
		return Head{}, fmt.Errorf("lock group: %w", err)
	}
	state, found, err := r.store.RouteOf(ctx, group, caller)
	if err != nil {
		return Head{}, fmt.Errorf("check sender: %w", err)
	}
	switch {
	case found && state == domain.RouteMember:
		return head, nil
	case found && state == domain.RouteRemoved:
		return Head{}, domain.ErrRemoved
	default:
		return Head{}, domain.ErrGroupNotFound
	}
}

// publishMembership announces a change of confirmed membership; final marks that the account has no route left in the group.
func publishMembership(ctx context.Context, outbox platform.Outbox, group, account []byte, member, final bool) error {
	err := outbox.Add(ctx, events.SubjectMembershipChanged, &events.MembershipChanged{GroupId: group, AccountId: account, Member: member, Final: final})
	if err != nil {
		return fmt.Errorf("publish membership: %w", err)
	}
	return nil
}

func (r *Rooms) publishAppended(ctx context.Context, group []byte, seq uint64, sender []byte, quiet bool, welcomes ...domain.Welcome) error {
	var welcomed [][]byte
	for _, w := range welcomes {
		if !slices.ContainsFunc(welcomed, func(a []byte) bool { return bytes.Equal(a, w.To.Account) }) {
			welcomed = append(welcomed, w.To.Account)
		}
	}
	if err := r.outbox.Add(ctx, events.SubjectEventAppended, &events.EventAppended{GroupId: group, Seq: seq, SenderDevice: sender, WelcomedAccounts: welcomed, Quiet: quiet}); err != nil {
		return fmt.Errorf("publish appended: %w", err)
	}
	return nil
}

// inSessionTx is inTx for a write made for the caller.
func (r *Rooms) inSessionTx(ctx context.Context, caller domain.Device, fn func(ctx context.Context) error) error {
	return r.inTx(ctx, func(ctx context.Context) error {
		if err := platform.CheckSession(ctx, r.devices, caller.Account, caller.Device); err != nil {
			return fmt.Errorf("check caller: %w", err)
		}
		return fn(ctx)
	})
}

func (r *Rooms) inTx(ctx context.Context, fn func(ctx context.Context) error) error {
	if err := r.tx.InTx(ctx, fn); err != nil {
		return fmt.Errorf("transaction: %w", err)
	}
	return nil
}
