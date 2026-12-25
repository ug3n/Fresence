package application

import (
	"bytes"
	"cmp"
	"context"
	"fmt"
	"slices"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// checkWelcomes bounds what one sender account has waiting. The account lock makes the total exact across its groups.
func (r *Rooms) checkWelcomes(ctx context.Context, sender []byte, welcomes []domain.Welcome, smallRemoval bool) error {
	if len(welcomes) == 0 {
		return nil
	}
	if err := r.store.LockAccount(ctx, sender); err != nil {
		return fmt.Errorf("lock account: %w", err)
	}
	held, err := r.store.AccountLogShare(ctx, sender)
	if err != nil {
		return fmt.Errorf("measure sender: %w", err)
	}
	size := welcomeBytes(welcomes)
	if held.Welcomes+int64(size) > r.senderWelcomes {
		return fmt.Errorf("sender welcomes: %w", domain.ErrWelcomeQuota)
	}
	return r.checkShare(ctx, sender, held, size, commitPass{smallRemoval: smallRemoval}, domain.ErrAccountLogQuota)
}

// admitWelcomes bounds what waits per device and lets Welcomes only to devices that exist, so that made-up recipients
// cannot multiply what waits for them. LockRecipients is the last lock of a commit: a commit that waited for another
// one while holding it would hold off the cleanup of a lost recipient, and that every other commit.
func (r *Rooms) admitWelcomes(ctx context.Context, group, sender []byte, welcomes []domain.Welcome) error {
	if len(welcomes) == 0 {
		return nil
	}
	if err := r.markStrangers(ctx, group, sender, welcomes); err != nil {
		return err
	}
	if err := r.checkDeviceWelcomes(ctx, sender, welcomes); err != nil {
		return err
	}
	if err := r.store.LockRecipients(ctx); err != nil {
		return fmt.Errorf("lock recipients: %w", err)
	}
	known, err := r.recipientsKnown(ctx, welcomes)
	if err != nil {
		return err
	}
	if !known {
		return fmt.Errorf("%w: welcome to an unknown device", domain.ErrMalformed)
	}
	return nil
}

// markStrangers marks the Welcomes whose recipient neither shares a confirmed room with the sender nor asked to join
// this one.
func (r *Rooms) markStrangers(ctx context.Context, group, sender []byte, welcomes []domain.Welcome) error {
	to := recipients(welcomes)
	friends, err := r.store.SharingRoom(ctx, sender, to)
	if err != nil {
		return fmt.Errorf("find shared rooms: %w", err)
	}
	asked, err := r.store.AskedToJoin(ctx, group, to)
	if err != nil {
		return fmt.Errorf("find join requests: %w", err)
	}
	for i, w := range welcomes {
		welcomes[i].Stranger = !bytes.Equal(w.To.Account, sender) && !friends[string(w.To.Account)] && !asked[string(w.To.Account)+string(w.To.Device)]
	}
	return nil
}

func recipients(welcomes []domain.Welcome) []domain.Device {
	to := make([]domain.Device, len(welcomes))
	for i, w := range welcomes {
		to[i] = w.To
	}
	return to
}

// recipientsKnown reports whether every Welcome goes to an active device of the account it names.
func (r *Rooms) recipientsKnown(ctx context.Context, welcomes []domain.Welcome) (bool, error) {
	devices := make([][]byte, len(welcomes))
	for i, w := range welcomes {
		devices[i] = w.To.Device
	}
	owners, err := r.devices.ActiveOwnersUnlocked(ctx, devices)
	if err != nil {
		return false, fmt.Errorf("check recipients: %w", err)
	}
	unknown := func(w domain.Welcome) bool { return !bytes.Equal(owners[string(w.To.Device)], w.To.Account) }
	return !slices.ContainsFunc(welcomes, unknown), nil
}

func welcomeBytes(welcomes []domain.Welcome) int {
	n := 0
	for _, w := range welcomes {
		n += len(w.Bytes)
	}
	return n
}

func (r *Rooms) checkDeviceWelcomes(ctx context.Context, sender []byte, welcomes []domain.Welcome) error {
	loads, err := r.store.WelcomeLoads(ctx, recipients(welcomes), sender)
	if err != nil {
		return fmt.Errorf("welcome loads: %w", err)
	}
	for _, w := range welcomes {
		load := loads[string(w.To.Account)+string(w.To.Device)]
		if load.Total >= domain.MaxPendingWelcomes || load.FromSender >= domain.MaxPendingPerSender || load.Bytes+int64(len(w.Bytes)) > domain.MaxPendingWelcomeBytes {
			return domain.ErrWelcomeQuota
		}
		if w.Stranger && (load.FromStrangers >= domain.MaxStrangerWelcomes || load.StrangerBytes+int64(len(w.Bytes)) > domain.MaxStrangerWelcomeBytes) {
			return fmt.Errorf("strangers: %w", domain.ErrWelcomeQuota)
		}
	}
	return nil
}

// addsRoom reports whether the account would be active in one room more once it is in the group. The account group does
// not count.
func (r *Rooms) addsRoom(ctx context.Context, group, account []byte) (bool, error) {
	if domain.IsAccountGroup(group, account) {
		return false, nil
	}
	active, err := r.store.IsActive(ctx, group, account)
	if err != nil {
		return false, fmt.Errorf("check account: %w", err)
	}
	return !active, nil
}

func (r *Rooms) countActiveRooms(ctx context.Context, account []byte) (int, error) {
	n, err := r.store.CountActiveRooms(ctx, account, domain.AccountGroupID(account))
	if err != nil {
		return 0, fmt.Errorf("count active rooms: %w", err)
	}
	return n, nil
}

func (r *Rooms) checkJoinedRooms(ctx context.Context, group, account []byte) error {
	added, err := r.addsRoom(ctx, group, account)
	if err != nil || !added {
		return err
	}
	n, err := r.countActiveRooms(ctx, account)
	if err != nil {
		return err
	}
	if n >= domain.MaxActiveRooms {
		return fmt.Errorf("join room: %w", domain.ErrRoomQuota)
	}
	return nil
}

// checkRooms refuses an account already in limits.MaxRooms rooms or that created MaxRoomsCreatedPerDay in the last day,
// since a left room stays stored. The account group is exempt.
// An account that is added to a room by a member passes the linked limits, because being added is how an account links;
// only creating a room is bound by the tier.
func (r *Rooms) checkRooms(ctx context.Context, account, group []byte, limits platform.Limits, tier platform.Tier) error {
	if domain.IsAccountGroup(group, account) {
		return nil
	}
	heads, err := r.store.ActiveRoomsOf(ctx, account)
	if err != nil {
		return fmt.Errorf("count rooms: %w", err)
	}
	rooms := slices.DeleteFunc(heads, func(h Head) bool { return domain.IsAccountGroup(h.ID, account) })
	created, err := r.store.CountCreatedSince(ctx, account, r.clock.Now().Add(-24*time.Hour))
	if err != nil {
		return fmt.Errorf("count created rooms: %w", err)
	}
	if created >= domain.MaxRoomsCreatedPerDay {
		return fmt.Errorf("rooms created today: %w", domain.ErrRoomQuota)
	}
	if len(rooms) >= limits.MaxRooms {
		return fmt.Errorf("create room: %w", r.tiers.Exceeded(tier, platform.LimitRooms, domain.ErrRoomQuota))
	}
	return nil
}

// checkLogCap bounds a log by the solo limit of the sender's tier and the log budgets. The account group always has one
// account, so the solo limit does not hold for it.
func (r *Rooms) checkLogCap(ctx context.Context, caller domain.Device, group []byte, head Head, size int, limits platform.Limits, tier platform.Tier) error {
	if domain.IsAccountGroup(group, caller.Account) {
		return r.checkAccountGroupLog(ctx, caller.Account, head, size, commitPass{})
	}
	if err := r.checkSoloLog(ctx, group, head, limits, tier); err != nil {
		return err
	}
	return r.checkLogBudget(ctx, caller, group, head, size, commitPass{})
}

// commitPass is what a commit may do past the caps that stop a message.
type commitPass struct {
	reserve      domain.LogUsage
	smallRemoval bool
}

// checkCommitBudget lets a commit into a full log within the reserve, so that a member can still be removed.
func (r *Rooms) checkCommitBudget(ctx context.Context, caller domain.Device, group []byte, head Head, size int, smallRemoval bool) error {
	if domain.IsAccountGroup(group, caller.Account) {
		return r.checkAccountGroupLog(ctx, caller.Account, head, size, commitPass{reserve: domain.LogUsage{Bytes: r.commitReserve.Bytes}, smallRemoval: smallRemoval})
	}
	return r.checkLogBudget(ctx, caller, group, head, size, commitPass{reserve: r.commitReserve, smallRemoval: smallRemoval})
}

// checkLogBudget bounds what one log holds, what the sender device holds in it and what the account that pays for the
// log holds.
func (r *Rooms) checkLogBudget(ctx context.Context, caller domain.Device, group []byte, head Head, size int, pass commitPass) error {
	if !head.Log.Takes(size, r.groupCap.Plus(pass.reserve)) {
		return fmt.Errorf("group log: %w", domain.ErrLogQuota)
	}
	share, err := r.store.DeviceLogBytes(ctx, group, caller.Device)
	if err != nil {
		return fmt.Errorf("measure device share: %w", err)
	}
	if share+uint64(size) > r.deviceBytes+pass.reserve.Bytes { //nolint:gosec // a message length
		return fmt.Errorf("device share: %w", domain.ErrLogQuota)
	}
	if head.ChargedTo == nil {
		if pass.smallRemoval {
			return nil
		}
		return r.checkTotalLog(ctx, size)
	}
	return r.checkPayer(ctx, head.ChargedTo, size, pass, domain.ErrLogQuota)
}

// checkAccountGroupLog lets a small removal past the budget of the account, so that an account whose rooms are full
// can still remove its own lost device.
func (r *Rooms) checkAccountGroupLog(ctx context.Context, account []byte, head Head, size int, pass commitPass) error {
	if !head.Log.Takes(size, r.accountGroupCap.Plus(pass.reserve)) {
		return fmt.Errorf("account group log: %w", domain.ErrAccountLogQuota)
	}
	if pass.smallRemoval {
		return nil
	}
	return r.checkPayer(ctx, account, size, pass, domain.ErrAccountLogQuota)
}

func (r *Rooms) checkPayer(ctx context.Context, payer []byte, size int, pass commitPass, overBudget error) error {
	held, err := r.store.AccountLogShare(ctx, payer)
	if err != nil {
		return fmt.Errorf("measure account logs: %w", err)
	}
	return r.checkShare(ctx, payer, held, size, pass, overBudget)
}

// checkShare bounds the logs and pending Welcomes of one account by the budget of its tier, and under a server cap by
// its fair share of what is free. What the account holds is read without an account lock: writes racing in different
// groups may pass either bound by an entry each.
func (r *Rooms) checkShare(ctx context.Context, payer []byte, held LogShare, size int, pass commitPass, overBudget error) error {
	limits, tier := r.tiers.Limits(ctx, payer)
	budget := max(cmp.Or(r.accountBytes, limits.MaxLogBytes), 0) + int64(pass.reserve.Bytes) //nolint:gosec // a constant of a few MiB
	after := held.Logs + held.Welcomes + int64(size)
	if after > budget {
		return fmt.Errorf("account logs: %w", r.tiers.Exceeded(tier, platform.LimitRoomLog, overBudget))
	}
	if r.totalBytes == 0 || pass.smallRemoval {
		return nil
	}
	if after > platform.FairShare(budget, r.totalBytes, held.Total) {
		return fmt.Errorf("account share of all logs: %w", domain.ErrLogServerQuota)
	}
	return nil
}

// checkAccountGroupCommit keeps the account group to the devices of its own account.
func checkAccountGroupCommit(caller domain.Device, group []byte, meta domain.Meta) error {
	if !domain.IsAccountGroup(group, caller.Account) {
		return nil
	}
	for _, d := range meta.Added {
		if !bytes.Equal(d.Account, caller.Account) {
			return domain.ErrNotAccount
		}
	}
	return nil
}

// checkSoloLog caps the log of a room that has one account by the solo limit of the sender's tier.
func (r *Rooms) checkSoloLog(ctx context.Context, group []byte, head Head, limits platform.Limits, tier platform.Tier) error {
	if head.Log.Events < uint64(max(limits.MaxSoloLogEvents, 0)) {
		return nil
	}
	accounts, err := r.store.ActiveAccounts(ctx, group)
	if err != nil {
		return fmt.Errorf("count accounts: %w", err)
	}
	if len(accounts) >= 2 {
		return nil
	}
	return fmt.Errorf("send message: %w", r.tiers.Exceeded(tier, platform.LimitRoomLog, domain.ErrLogQuota))
}
