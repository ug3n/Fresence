package infrastructure

import (
	"context"
	"errors"
	"fmt"
	"math"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/infrastructure/db"
)

const uniqueViolation = "23505"

// Store keeps the rooms schema in Postgres; its queries join the transaction of ctx.
type Store struct {
	pool *pgxpool.Pool
}

func NewStore(pool *pgxpool.Pool) *Store {
	return &Store{pool: pool}
}

func (s *Store) q(ctx context.Context) *db.Queries {
	return db.New(platform.Querier(ctx, s.pool))
}

func (s *Store) LockAccount(ctx context.Context, account []byte) error {
	return wrap("lock account", platform.LockXact(ctx, s.pool, "rooms", "account", account))
}

func (s *Store) LockRecipients(ctx context.Context) error {
	return wrap("lock recipients", platform.LockXactShared(ctx, s.pool, "rooms", "recipients", nil))
}

func (s *Store) AwaitRecipientWriters(ctx context.Context) error {
	return wrap("await recipient writers", platform.PassLock(ctx, s.pool, "rooms", "recipients", nil))
}

func (s *Store) DeleteAccountWelcomes(ctx context.Context, account []byte) error {
	return wrap("delete account welcomes", s.q(ctx).DeleteAccountWelcomes(ctx, account))
}

func dbSeq(seq uint64) int64 { return int64(seq & math.MaxInt64) } //nolint:gosec // masked

func fromDB(n int64) uint64 { return uint64(max(n, 0)) }

func ts(t time.Time) pgtype.Timestamptz { return pgtype.Timestamptz{Time: t, Valid: true} }

func wrap(what string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", what, err)
}

func (s *Store) InsertGroup(ctx context.Context, id, chargedTo []byte, now time.Time) error {
	err := s.q(ctx).InsertGroup(ctx, db.InsertGroupParams{ID: id, CreatedAt: ts(now), CreatorAccount: chargedTo})
	var pgErr *pgconn.PgError
	if errors.As(err, &pgErr) && pgErr.Code == uniqueViolation {
		return domain.ErrGroupExists
	}
	return wrap("insert group", err)
}

func (s *Store) ReserveAccountGroup(ctx context.Context, group, account []byte) error {
	err := s.q(ctx).ReserveAccountGroup(ctx, db.ReserveAccountGroupParams{GroupID: group, AccountID: account})
	return wrap("reserve account group", err)
}

func (s *Store) AccountGroupOwner(ctx context.Context, group []byte) ([]byte, bool, error) {
	account, err := s.q(ctx).AccountGroupOwner(ctx, group)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, wrap("read account group owner", err)
	}
	return account, true, nil
}

func (s *Store) LockGroup(ctx context.Context, id []byte) (application.Head, error) {
	row, err := s.q(ctx).LockGroup(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Head{}, domain.ErrGroupNotFound
	}
	if err != nil {
		return application.Head{}, wrap("lock group", err)
	}
	return application.Head{
		ID: id, Epoch: fromDB(row.Epoch), HeadSeq: fromDB(row.HeadSeq), LastTime: row.LastCommitAt.Time,
		Log: domain.LogUsage{Events: fromDB(row.LogCount), Bytes: fromDB(row.LogBytes)}, ChargedTo: row.CreatorAccount,
	}, nil
}

func (s *Store) Head(ctx context.Context, id []byte) (application.Head, error) {
	row, err := s.q(ctx).GroupHead(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Head{}, domain.ErrGroupNotFound
	}
	if err != nil {
		return application.Head{}, wrap("group head", err)
	}
	return application.Head{ID: id, Epoch: fromDB(row.Epoch), HeadSeq: fromDB(row.HeadSeq), ExpiredSeq: fromDB(row.ExpiredSeq)}, nil
}

func (s *Store) addEntry(ctx context.Context, id []byte, seq, epoch uint64, kind domain.Kind, sender, msg, slot []byte, now time.Time) error {
	if len(slot) == 0 {
		slot = nil
	}
	return wrap("add log entry", s.q(ctx).AddLogEntry(ctx, db.AddLogEntryParams{
		GroupID: id, Seq: dbSeq(seq), Epoch: dbSeq(epoch), Kind: int16(kind), SenderDevice: sender, Message: msg, CreatedAt: ts(now), Slot: slot,
	}))
}

func (s *Store) AppendMessage(ctx context.Context, id []byte, seq, epoch uint64, kind domain.Kind, sender, msg, slot []byte, now time.Time) error {
	if err := s.q(ctx).AdvanceMessage(ctx, db.AdvanceMessageParams{ID: id, Size: int64(len(msg))}); err != nil {
		return wrap("advance group", err)
	}
	return s.addEntry(ctx, id, seq, epoch, kind, sender, msg, slot, now)
}

func (s *Store) AppendCommit(ctx context.Context, id []byte, seq, epoch uint64, sender, msg []byte, now time.Time) error {
	if err := s.q(ctx).AdvanceCommit(ctx, db.AdvanceCommitParams{ID: id, LastCommitAt: ts(now), Size: int64(len(msg))}); err != nil {
		return wrap("advance group", err)
	}
	return s.addEntry(ctx, id, seq, epoch, domain.KindCommit, sender, msg, nil, now)
}

func (s *Store) CountRooms(ctx context.Context) (int64, error) {
	n, err := s.q(ctx).CountRooms(ctx)
	return n, wrap("count rooms", err)
}

func (s *Store) RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error) {
	account, err := s.q(ctx).RoomCreator(ctx, group)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, wrap("read room creator", err)
	}
	return account, true, nil
}

func (s *Store) LogPageBytes(ctx context.Context, id []byte, after uint64, limit, maxBytes int) (int, error) {
	n, err := s.q(ctx).LogPageBytes(ctx, db.LogPageBytesParams{
		GroupID: id, After: dbSeq(after), MaxEntries: int32(min(limit, math.MaxInt32)), MaxBytes: int64(maxBytes), //nolint:gosec // bounded
	})
	return int(n), wrap("size log page", err)
}

func (s *Store) LogAfter(ctx context.Context, id []byte, after uint64, limit, maxBytes int) ([]application.Entry, error) {
	rows, err := s.q(ctx).ListLogAfter(ctx, db.ListLogAfterParams{
		GroupID: id, After: dbSeq(after), MaxEntries: int32(min(limit, math.MaxInt32)), MaxBytes: int64(maxBytes), //nolint:gosec // bounded
	})
	if err != nil {
		return nil, wrap("list log", err)
	}
	out := make([]application.Entry, len(rows))
	for i, r := range rows {
		out[i] = application.Entry{Seq: fromDB(r.Seq), Epoch: fromDB(r.Epoch), Kind: domain.Kind(r.Kind), Message: r.Message, At: r.CreatedAt.Time}
	}
	return out, nil
}

func (s *Store) CountProposals(ctx context.Context, id []byte, epoch uint64, device []byte) (int64, error) {
	n, err := s.q(ctx).CountProposals(ctx, db.CountProposalsParams{GroupID: id, Epoch: dbSeq(epoch), SenderDevice: device})
	return n, wrap("count proposals", err)
}

func (s *Store) HasMessageOfOthersAfter(ctx context.Context, id []byte, after uint64, device []byte) (bool, error) {
	found, err := s.q(ctx).HasMessageOfOthersAfter(ctx, db.HasMessageOfOthersAfterParams{GroupID: id, AfterSeq: dbSeq(after), SenderDevice: device})
	return found, wrap("messages of others", err)
}

func (s *Store) CommitAt(ctx context.Context, id []byte, epoch uint64) (application.CommitEntry, bool, error) {
	row, err := s.q(ctx).CommitAt(ctx, db.CommitAtParams{GroupID: id, Epoch: dbSeq(epoch)})
	if errors.Is(err, pgx.ErrNoRows) {
		return application.CommitEntry{}, false, nil
	}
	if err != nil {
		return application.CommitEntry{}, false, wrap("commit at epoch", err)
	}
	return application.CommitEntry{Seq: fromDB(row.Seq), Sender: row.SenderDevice, Message: row.Message}, true, nil
}

func (s *Store) DropSlot(ctx context.Context, id, sender, slot []byte) (uint64, bool, error) {
	size, err := s.q(ctx).DropSlot(ctx, db.DropSlotParams{GroupID: id, SenderDevice: sender, Slot: slot})
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, false, nil
	}
	return fromDB(size), err == nil, wrap("drop slot", err)
}

func (s *Store) DeviceLogBytes(ctx context.Context, id, device []byte) (uint64, error) {
	n, err := s.q(ctx).DeviceLogBytes(ctx, db.DeviceLogBytesParams{GroupID: id, SenderDevice: device})
	return fromDB(n), wrap("device log bytes", err)
}

func (s *Store) AccountLogShare(ctx context.Context, account []byte) (application.LogShare, error) {
	row, err := s.q(ctx).AccountLogShare(ctx, db.AccountLogShareParams{Account: account, AccountGroup: domain.AccountGroupID(account)})
	if err != nil {
		return application.LogShare{}, wrap("account log share", err)
	}
	return application.LogShare{Logs: row.Logs, Welcomes: row.Welcomes, Total: row.Total}, nil
}

func (s *Store) TotalLogBytes(ctx context.Context) (uint64, error) {
	n, err := s.q(ctx).TotalLogBytes(ctx)
	return fromDB(n), wrap("total log bytes", err)
}

func (s *Store) ExpireLog(ctx context.Context, before time.Time, chunk int32) (int64, error) {
	n, err := s.q(ctx).ExpireLog(ctx, db.ExpireLogParams{Before: ts(before), Chunk: chunk})
	return n, wrap("expire log", err)
}

func (s *Store) SetRoute(ctx context.Context, group []byte, d domain.Device, state domain.RouteState, removedSeq uint64) error {
	return wrap("set route", s.q(ctx).UpsertRoute(ctx, db.UpsertRouteParams{
		GroupID: group, AccountID: d.Account, DeviceID: d.Device, State: int16(state), RemovedSeq: dbSeq(removedSeq),
	}))
}

func (s *Store) RouteOf(ctx context.Context, group []byte, d domain.Device) (domain.RouteState, bool, error) {
	state, err := s.q(ctx).RouteState(ctx, db.RouteStateParams{GroupID: group, AccountID: d.Account, DeviceID: d.Device})
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, false, nil
	}
	return domain.RouteState(state), err == nil, wrap("check device", err)
}

func (s *Store) DeleteRoute(ctx context.Context, group []byte, d domain.Device) error {
	return wrap("delete route", s.q(ctx).DeleteRoute(ctx, db.DeleteRouteParams{GroupID: group, AccountID: d.Account, DeviceID: d.Device}))
}

func (s *Store) RemoveAccountRoutes(ctx context.Context, group, account []byte, removedSeq uint64) error {
	return wrap("remove account routes", s.q(ctx).RemoveAccountRoutes(ctx, db.RemoveAccountRoutesParams{GroupID: group, AccountID: account, RemovedSeq: dbSeq(removedSeq)}))
}

func (s *Store) ConfirmRoute(ctx context.Context, group []byte, d domain.Device) (bool, error) {
	n, err := s.q(ctx).ConfirmRoute(ctx, db.ConfirmRouteParams{GroupID: group, AccountID: d.Account, DeviceID: d.Device})
	return n > 0, wrap("confirm route", err)
}

func (s *Store) DeletePendingRoute(ctx context.Context, group []byte, d domain.Device) error {
	return wrap("delete pending route", s.q(ctx).DeletePendingRoute(ctx, db.DeletePendingRouteParams{GroupID: group, AccountID: d.Account, DeviceID: d.Device}))
}

func (s *Store) RemovedSeq(ctx context.Context, group, account []byte) (uint64, error) {
	n, err := s.q(ctx).RemovedSeq(ctx, db.RemovedSeqParams{GroupID: group, AccountID: account})
	return fromDB(n), wrap("removal seq", err)
}

func (s *Store) DeviceRemovedSeq(ctx context.Context, group []byte, d domain.Device) (uint64, bool, error) {
	n, err := s.q(ctx).DeviceRemovedSeq(ctx, db.DeviceRemovedSeqParams{GroupID: group, AccountID: d.Account, DeviceID: d.Device})
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, false, nil
	}
	return fromDB(n), err == nil, wrap("device removal seq", err)
}

func (s *Store) EverAdded(ctx context.Context, group, account []byte) (bool, error) {
	ok, err := s.q(ctx).HasRoute(ctx, db.HasRouteParams{GroupID: group, AccountID: account})
	return ok, wrap("check route", err)
}

func (s *Store) RoomsOf(ctx context.Context, account []byte) ([]application.Head, error) {
	rows, err := s.q(ctx).RoomsOf(ctx, account)
	if err != nil {
		return nil, wrap("list rooms", err)
	}
	out := make([]application.Head, len(rows))
	for i, r := range rows {
		out[i] = application.Head{ID: r.ID, Epoch: fromDB(r.Epoch), HeadSeq: fromDB(r.HeadSeq)}
	}
	return out, nil
}

func (s *Store) ActiveRoomsOf(ctx context.Context, account []byte) ([]application.Head, error) {
	rows, err := s.q(ctx).ActiveRoomsOf(ctx, account)
	if err != nil {
		return nil, wrap("list active rooms", err)
	}
	out := make([]application.Head, len(rows))
	for i, r := range rows {
		out[i] = application.Head{ID: r.ID, Epoch: fromDB(r.Epoch), HeadSeq: fromDB(r.HeadSeq)}
	}
	return out, nil
}

func (s *Store) CountActiveRooms(ctx context.Context, account, except []byte) (int, error) {
	n, err := s.q(ctx).CountActiveRooms(ctx, db.CountActiveRoomsParams{Account: account, AccountGroup: except})
	return int(n), wrap("count active rooms", err)
}

func (s *Store) DeleteAccountRoutes(ctx context.Context, account []byte) error {
	return wrap("delete routes", s.q(ctx).DeleteAccountRoutes(ctx, account))
}

func (s *Store) ActiveAccounts(ctx context.Context, group []byte) ([][]byte, error) {
	out, err := s.q(ctx).ActiveAccounts(ctx, group)
	return out, wrap("list accounts", err)
}

func (s *Store) Peers(ctx context.Context, account []byte) ([][]byte, error) {
	out, err := s.q(ctx).Peers(ctx, account)
	return out, wrap("list peers", err)
}

func (s *Store) IsActive(ctx context.Context, group, account []byte) (bool, error) {
	ok, err := s.q(ctx).IsActiveAccount(ctx, db.IsActiveAccountParams{GroupID: group, AccountID: account})
	return ok, wrap("check account", err)
}

func (s *Store) SharesGroup(ctx context.Context, a, b []byte) (bool, error) {
	ok, err := s.q(ctx).SharesGroup(ctx, db.SharesGroupParams{AccountID: a, AccountID_2: b})
	return ok, wrap("check shared group", err)
}

func (s *Store) AddWelcome(ctx context.Context, group, sender []byte, w domain.Welcome, now time.Time) error {
	return wrap("add welcome", s.q(ctx).AddWelcome(ctx, db.AddWelcomeParams{
		GroupID: group, AccountID: w.To.Account, DeviceID: w.To.Device, KeyPackageRef: w.KeyRef, Welcome: w.Bytes, CreatedAt: ts(now), SenderAccount: sender, Stranger: w.Stranger,
	}))
}

func (s *Store) WelcomeLoads(ctx context.Context, to []domain.Device, sender []byte) (map[string]application.WelcomeLoad, error) {
	accounts, devices := columns(to)
	rows, err := s.q(ctx).WelcomeLoads(ctx, db.WelcomeLoadsParams{Sender: sender, Accounts: accounts, Devices: devices})
	if err != nil {
		return nil, wrap("welcome loads", err)
	}
	loads := make(map[string]application.WelcomeLoad, len(rows))
	for _, row := range rows {
		loads[string(row.AccountID)+string(row.DeviceID)] = application.WelcomeLoad{Total: row.Total, Bytes: row.Bytes, FromSender: row.FromSender, FromStrangers: row.FromStrangers, StrangerBytes: row.StrangerBytes}
	}
	return loads, nil
}

func (s *Store) SharingRoom(ctx context.Context, account []byte, with []domain.Device) (map[string]bool, error) {
	accounts, _ := columns(with)
	rows, err := s.q(ctx).AccountsSharingRoom(ctx, db.AccountsSharingRoomParams{Account: account, Others: accounts})
	if err != nil {
		return nil, wrap("accounts sharing a room", err)
	}
	sharing := make(map[string]bool, len(rows))
	for _, a := range rows {
		sharing[string(a)] = true
	}
	return sharing, nil
}

func (s *Store) AskedToJoin(ctx context.Context, group []byte, of []domain.Device) (map[string]bool, error) {
	accounts, devices := columns(of)
	rows, err := s.q(ctx).DevicesAskingToJoin(ctx, db.DevicesAskingToJoinParams{GroupID: group, Accounts: accounts, Devices: devices})
	if err != nil {
		return nil, wrap("devices asking to join", err)
	}
	asked := make(map[string]bool, len(rows))
	for _, row := range rows {
		asked[string(row.JoinerAccountID)+string(row.JoinerDeviceKey)] = true
	}
	return asked, nil
}

func columns(of []domain.Device) (accounts, devices [][]byte) {
	for _, d := range of {
		accounts = append(accounts, d.Account)
		devices = append(devices, d.Device)
	}
	return accounts, devices
}

func (s *Store) WelcomeSizes(ctx context.Context, to domain.Device) ([]uint64, int, error) {
	row, err := s.q(ctx).PendingWelcomeSizes(ctx, db.PendingWelcomeSizesParams{AccountID: to.Account, DeviceID: to.Device})
	if err != nil {
		return nil, 0, wrap("size welcomes", err)
	}
	ids := make([]uint64, len(row.Ids))
	for i, id := range row.Ids {
		ids[i] = fromDB(id)
	}
	return ids, int(row.Bytes), nil
}

func (s *Store) Welcomes(ctx context.Context, to domain.Device, ids []uint64) ([]application.PendingWelcome, error) {
	list := make([]int64, len(ids))
	for i, id := range ids {
		list[i] = dbSeq(id)
	}
	rows, err := s.q(ctx).ListWelcomes(ctx, db.ListWelcomesParams{AccountID: to.Account, DeviceID: to.Device, Ids: list})
	if err != nil {
		return nil, wrap("list welcomes", err)
	}
	out := make([]application.PendingWelcome, len(rows))
	for i, r := range rows {
		out[i] = application.PendingWelcome{ID: fromDB(r.ID), Group: r.GroupID, KeyRef: r.KeyPackageRef, Bytes: r.Welcome}
	}
	return out, nil
}

func (s *Store) PendingGroups(ctx context.Context, to domain.Device, ids []uint64) ([]application.PendingWelcome, error) {
	rows, err := s.q(ctx).PendingWelcomeGroups(ctx, db.PendingWelcomeGroupsParams{Account: to.Account, Device: to.Device, Ids: dbSeqs(ids)})
	if err != nil {
		return nil, wrap("find welcomed groups", err)
	}
	out := make([]application.PendingWelcome, len(rows))
	for i, r := range rows {
		out[i] = application.PendingWelcome{ID: fromDB(r.ID), Group: r.GroupID}
	}
	return out, nil
}

func (s *Store) Ack(ctx context.Context, to domain.Device, ids []uint64) ([][]byte, error) {
	groups, err := s.q(ctx).AckWelcomes(ctx, db.AckWelcomesParams{AccountID: to.Account, DeviceID: to.Device, Column3: dbSeqs(ids)})
	return groups, wrap("ack welcomes", err)
}

func dbSeqs(seqs []uint64) []int64 {
	out := make([]int64, len(seqs))
	for i, s := range seqs {
		out[i] = dbSeq(s)
	}
	return out
}

func (s *Store) ExpireWelcomes(ctx context.Context, before time.Time, chunk int32) (int64, error) {
	n, err := s.q(ctx).ExpireWelcomes(ctx, db.ExpireWelcomesParams{Before: ts(before), Chunk: chunk})
	return n, wrap("expire welcomes", err)
}

func (s *Store) CountCreatedSince(ctx context.Context, account []byte, since time.Time) (int64, error) {
	n, err := s.q(ctx).CountCreatedSince(ctx, db.CountCreatedSinceParams{Account: account, Since: ts(since)})
	return n, wrap("count created rooms", err)
}

func (s *Store) InsertInvite(ctx context.Context, group, id []byte, owner domain.Device, expires, now time.Time) (bool, error) {
	n, err := s.q(ctx).InsertInvite(ctx, db.InsertInviteParams{
		GroupID: group, InviteID: id, AccountID: owner.Account, DeviceID: owner.Device, ExpiresAt: ts(expires), CreatedAt: ts(now),
	})
	return n > 0, wrap("insert invite", err)
}

func (s *Store) CountLiveInvites(ctx context.Context, owner domain.Device, now time.Time) (int64, error) {
	n, err := s.q(ctx).CountLiveInvites(ctx, db.CountLiveInvitesParams{AccountID: owner.Account, DeviceID: owner.Device, ExpiresAt: ts(now)})
	return n, wrap("count invites", err)
}

func (s *Store) LockInvite(ctx context.Context, group, id []byte) (application.Invite, bool, error) {
	row, err := s.q(ctx).LockInvite(ctx, db.LockInviteParams{GroupID: group, InviteID: id})
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Invite{}, false, nil
	}
	if err != nil {
		return application.Invite{}, false, wrap("lock invite", err)
	}
	return application.Invite{Account: row.AccountID, Device: row.DeviceID, Expires: row.ExpiresAt.Time}, true, nil
}

func (s *Store) LockInvitesOf(ctx context.Context, owner domain.Device) ([]application.InviteID, error) {
	rows, err := s.q(ctx).LockInvitesOf(ctx, db.LockInvitesOfParams{AccountID: owner.Account, DeviceID: owner.Device})
	if err != nil {
		return nil, wrap("lock invites", err)
	}
	out := make([]application.InviteID, len(rows))
	for i, r := range rows {
		out[i] = application.InviteID{Group: r.GroupID, Invite: r.InviteID}
	}
	return out, nil
}

func (s *Store) DeleteAccountJoins(ctx context.Context, joiner []byte) error {
	if err := s.q(ctx).DeleteAccountRequests(ctx, joiner); err != nil {
		return wrap("delete account requests", err)
	}
	return wrap("delete account refusals", s.q(ctx).DeleteAccountRefusals(ctx, joiner))
}

func (s *Store) DeleteInvite(ctx context.Context, group, id []byte) error {
	return wrap("delete invite", s.q(ctx).DeleteInvite(ctx, db.DeleteInviteParams{GroupID: group, InviteID: id}))
}

func (s *Store) RefuseRequest(ctx context.Context, group, invite, request []byte, now time.Time) ([][]byte, error) {
	accounts, err := s.q(ctx).RefuseRequest(ctx, db.RefuseRequestParams{GroupID: group, InviteID: invite, RequestID: request, CreatedAt: ts(now)})
	return accounts, wrap("refuse request", err)
}

func (s *Store) RefuseRequestsOfInvite(ctx context.Context, group, invite []byte, now time.Time) ([][]byte, error) {
	accounts, err := s.q(ctx).RefuseRequestsOfInvite(ctx, db.RefuseRequestsOfInviteParams{GroupID: group, InviteID: invite, CreatedAt: ts(now)})
	return accounts, wrap("refuse requests of invite", err)
}

func (s *Store) DropRefusal(ctx context.Context, group []byte, joiner domain.Device) error {
	return wrap("drop refusal", s.q(ctx).DropRefusal(ctx, db.DropRefusalParams{GroupID: group, AccountID: joiner.Account, DeviceID: joiner.Device}))
}

func (s *Store) Refusals(ctx context.Context, joiner domain.Device) ([]application.JoinRefusal, error) {
	rows, err := s.q(ctx).ListRefusals(ctx, db.ListRefusalsParams{AccountID: joiner.Account, DeviceID: joiner.Device})
	if err != nil {
		return nil, wrap("list refusals", err)
	}
	out := make([]application.JoinRefusal, len(rows))
	for i, r := range rows {
		out[i] = application.JoinRefusal{Group: r.GroupID, Request: r.RequestID}
	}
	return out, nil
}

func (s *Store) ExpireRefusals(ctx context.Context, before time.Time, chunk int32) (int64, error) {
	n, err := s.q(ctx).ExpireRefusals(ctx, db.ExpireRefusalsParams{Before: ts(before), Chunk: chunk})
	return n, wrap("expire refusals", err)
}

func (s *Store) CountRequests(ctx context.Context, group, invite, account []byte) (int64, int64, error) {
	row, err := s.q(ctx).CountRequests(ctx, db.CountRequestsParams{GroupID: group, InviteID: invite, Account: account})
	return row.Total, row.OfAccount, wrap("count requests", err)
}

func (s *Store) DropRequestsOf(ctx context.Context, group []byte, joiner domain.Device) error {
	return wrap("drop requests", s.q(ctx).DropRequestsOf(ctx, db.DropRequestsOfParams{
		GroupID: group, JoinerAccountID: joiner.Account, JoinerDeviceKey: joiner.Device,
	}))
}

func (s *Store) HoldsRequest(ctx context.Context, r application.JoinRequest) (bool, error) {
	held, err := s.q(ctx).HoldsRequest(ctx, db.HoldsRequestParams{
		GroupID: r.Group, InviteID: r.Invite, RequestID: r.Request, JoinerAccountID: r.JoinerAccount, JoinerDeviceKey: r.JoinerKey, Mac: r.MAC,
	})
	return held, wrap("find request", err)
}

func (s *Store) InsertRequest(ctx context.Context, r application.JoinRequest, now time.Time) (bool, error) {
	n, err := s.q(ctx).InsertRequest(ctx, db.InsertRequestParams{
		GroupID: r.Group, InviteID: r.Invite, RequestID: r.Request, JoinerAccountID: r.JoinerAccount, JoinerDeviceKey: r.JoinerKey, Mac: r.MAC, CopyBroken: r.CopyBroken, CreatedAt: ts(now),
	})
	return n > 0, wrap("insert request", err)
}

func (s *Store) Requests(ctx context.Context, owner domain.Device, now time.Time) ([]application.JoinRequest, error) {
	rows, err := s.q(ctx).ListRequests(ctx, db.ListRequestsParams{AccountID: owner.Account, DeviceID: owner.Device, ExpiresAt: ts(now)})
	if err != nil {
		return nil, wrap("list requests", err)
	}
	out := make([]application.JoinRequest, len(rows))
	for i, r := range rows {
		out[i] = application.JoinRequest{
			Group: r.GroupID, Invite: r.InviteID, Request: r.RequestID,
			JoinerAccount: r.JoinerAccountID, JoinerKey: r.JoinerDeviceKey, MAC: r.Mac, CopyBroken: r.CopyBroken,
		}
	}
	return out, nil
}

func (s *Store) ExpireRequests(ctx context.Context, before time.Time, chunk int32) (int64, error) {
	n, err := s.q(ctx).ExpireRequests(ctx, db.ExpireRequestsParams{Before: ts(before), Chunk: chunk})
	return n, wrap("expire requests", err)
}

func (s *Store) LockExpiredInvites(ctx context.Context, now time.Time, chunk int32) ([]application.InviteID, error) {
	rows, err := s.q(ctx).LockExpiredInvites(ctx, db.LockExpiredInvitesParams{Before: ts(now), Chunk: chunk})
	if err != nil {
		return nil, wrap("lock expired invites", err)
	}
	out := make([]application.InviteID, len(rows))
	for i, r := range rows {
		out[i] = application.InviteID{Group: r.GroupID, Invite: r.InviteID}
	}
	return out, nil
}
