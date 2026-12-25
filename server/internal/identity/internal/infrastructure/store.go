package infrastructure

import (
	"context"
	"errors"
	"fmt"
	"math"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/db"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Store keeps the identity schema in Postgres; its queries join the transaction of ctx.
type Store struct {
	pool *pgxpool.Pool
}

func NewStore(pool *pgxpool.Pool) *Store {
	return &Store{pool: pool}
}

func (s *Store) q(ctx context.Context) *db.Queries {
	return db.New(platform.Querier(ctx, s.pool))
}

// dbSeq clears the top bit: seqs are far below it, and bigint has no unsigned form.
func dbSeq(seq uint64) int64 { return int64(seq & math.MaxInt64) }

func ts(t time.Time) pgtype.Timestamptz {
	return pgtype.Timestamptz{Time: t, Valid: true}
}

func (s *Store) CreateAccount(ctx context.Context, id []byte, registeredWith string, now time.Time) error {
	q := s.q(ctx)
	n, err := q.CreateAccount(ctx, db.CreateAccountParams{ID: id, CreatedAt: ts(now), RegisteredWith: registeredWith})
	if err != nil {
		return wrap("create account", err)
	}
	if n > 0 {
		return nil
	}
	erased, err := q.AccountErased(ctx, id)
	if err != nil {
		return wrap("account erased", err)
	}
	if erased {
		return application.ErrAccountErased
	}
	return application.ErrAccountExists
}

func (s *Store) LockAccount(ctx context.Context, id []byte) error {
	if err := platform.LockXact(ctx, s.pool, "identity", "account", id); err != nil {
		return wrap("lock account", err)
	}
	_, err := s.q(ctx).LockAccount(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.ErrAccountNotFound
	}
	return wrap("lock account", err)
}

func (s *Store) ActiveOwners(ctx context.Context, devices [][]byte) (map[string][]byte, error) {
	rows, err := s.q(ctx).ActiveOwners(ctx, devices)
	if err != nil {
		return nil, wrap("active owners", err)
	}
	owners := make(map[string][]byte, len(rows))
	for _, row := range rows {
		owners[string(row.DeviceID)] = row.AccountID
	}
	return owners, nil
}

// The state is read in a statement of its own, after the lock: a statement that waited for the lock itself
// would read from a snapshot older than the lock.
func (s *Store) LockAccountShared(ctx context.Context, id []byte) (application.AccountState, error) {
	if err := platform.LockXactShared(ctx, s.pool, "identity", "account", id); err != nil {
		return application.AccountState{}, wrap("lock account shared", err)
	}
	row, err := s.q(ctx).AccountState(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return application.AccountState{}, application.ErrAccountNotFound
	}
	if err != nil {
		return application.AccountState{}, wrap("lock account shared", err)
	}
	return application.AccountState{Head: uint64(max(row.HeadSeq, 0)), Closed: row.Closed}, nil
}

func (s *Store) DeviceLive(ctx context.Context, account, device []byte) (bool, error) {
	live, err := s.q(ctx).DeviceLive(ctx, db.DeviceLiveParams{DeviceID: device, AccountID: account})
	return live, wrap("device live", err)
}

func (s *Store) DeviceActive(ctx context.Context, account, device []byte) (bool, error) {
	active, err := s.q(ctx).DeviceActive(ctx, db.DeviceActiveParams{DeviceID: device, AccountID: account})
	return active, wrap("device active", err)
}

func (s *Store) Heads(ctx context.Context, ids [][]byte) (map[string]uint64, error) {
	rows, err := s.q(ctx).ListAccountHeads(ctx, ids)
	if err != nil {
		return nil, wrap("list account heads", err)
	}
	heads := make(map[string]uint64, len(rows))
	for _, r := range rows {
		heads[string(r.ID)] = uint64(max(r.HeadSeq, 0))
	}
	return heads, nil
}

func (s *Store) MarkRevoked(ctx context.Context, account, device []byte) error {
	return wrap("mark device revoked", s.q(ctx).MarkDeviceRevoked(ctx, db.MarkDeviceRevokedParams{AccountID: account, DeviceID: device}))
}

func (s *Store) MarkClosed(ctx context.Context, id []byte) error {
	return wrap("mark account closed", s.q(ctx).MarkAccountClosed(ctx, id))
}

func (s *Store) ChainErased(ctx context.Context, id []byte) (bool, error) {
	erased, err := s.q(ctx).AccountErased(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return false, application.ErrAccountNotFound
	}
	return erased, wrap("account erased", err)
}

func (s *Store) AddKeyPackages(ctx context.Context, account, device []byte, keyPackages [][]byte, now time.Time) error {
	return wrap("add key packages", s.q(ctx).AddKeyPackages(ctx, db.AddKeyPackagesParams{
		AccountID: account, DeviceID: device, KeyPackages: keyPackages, CreatedAt: ts(now),
	}))
}

func (s *Store) KeyPackageUsage(ctx context.Context, account []byte) (application.KeyPackageUsage, error) {
	row, err := s.q(ctx).KeyPackageUsage(ctx, account)
	return application.KeyPackageUsage{
		Devices: row.Devices, AccountBytes: row.AccountBytes, TotalBytes: row.TotalBytes,
	}, wrap("key package usage", err)
}

func (s *Store) CountKeyPackages(ctx context.Context, account, device []byte) (int, error) {
	n, err := s.q(ctx).CountKeyPackages(ctx, db.CountKeyPackagesParams{AccountID: account, DeviceID: device})
	return int(n), wrap("count key packages", err)
}

func (s *Store) TakeKeyPackage(ctx context.Context, account, device []byte, since time.Time) ([]byte, bool, error) {
	kp, err := s.q(ctx).TakeKeyPackage(ctx, db.TakeKeyPackageParams{AccountID: account, DeviceID: device, CreatedAt: ts(since)})
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, wrap("take key package", err)
	}
	return kp, true, nil
}

func (s *Store) SetLastResortKeyPackage(ctx context.Context, account, device, keyPackage []byte, now time.Time) error {
	return wrap("set last resort key package", s.q(ctx).UpsertLastResortKeyPackage(ctx, db.UpsertLastResortKeyPackageParams{
		AccountID: account, DeviceID: device, KeyPackage: keyPackage, CreatedAt: ts(now),
	}))
}

func (s *Store) LastResortKeyPackage(ctx context.Context, account, device []byte) ([]byte, bool, error) {
	kp, err := s.q(ctx).GetLastResortKeyPackage(ctx, db.GetLastResortKeyPackageParams{AccountID: account, DeviceID: device})
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, wrap("last resort key package", err)
	}
	return kp, true, nil
}

func (s *Store) DeleteDeviceKeyPackages(ctx context.Context, account, device []byte) error {
	q := s.q(ctx)
	if err := q.DeleteDeviceLastResortKeyPackage(ctx, db.DeleteDeviceLastResortKeyPackageParams{AccountID: account, DeviceID: device}); err != nil {
		return wrap("delete device last resort key package", err)
	}
	return wrap("delete device key packages", q.DeleteDeviceKeyPackages(ctx, db.DeleteDeviceKeyPackagesParams{AccountID: account, DeviceID: device}))
}

func (s *Store) DeleteDeviceKeyPackagesBefore(ctx context.Context, account, device []byte, before time.Time) (int64, error) {
	n, err := s.q(ctx).DeleteDeviceKeyPackagesBefore(ctx, db.DeleteDeviceKeyPackagesBeforeParams{AccountID: account, DeviceID: device, CreatedAt: ts(before)})
	return n, wrap("delete stale device key packages", err)
}

func (s *Store) DeleteAccountKeyPackages(ctx context.Context, account []byte) error {
	q := s.q(ctx)
	if err := q.DeleteAccountLastResortKeyPackages(ctx, account); err != nil {
		return wrap("delete account last resort key packages", err)
	}
	return wrap("delete account key packages", q.DeleteAccountKeyPackages(ctx, account))
}

func (s *Store) DeleteKeyPackagesBefore(ctx context.Context, before time.Time, chunk int) (int64, error) {
	n, err := s.q(ctx).DeleteKeyPackagesBefore(ctx, db.DeleteKeyPackagesBeforeParams{Before: ts(before), Chunk: int32(chunk)}) //nolint:gosec // a constant
	return n, wrap("delete old key packages", err)
}

func (s *Store) LockKeyPackages(ctx context.Context, device []byte) error {
	return wrap("lock key packages", platform.LockXact(ctx, s.pool, "identity", "key_packages", device))
}

func (s *Store) LockSessions(ctx context.Context, device []byte) error {
	return wrap("lock sessions", platform.LockXact(ctx, s.pool, "identity", "sessions", device))
}

func (s *Store) TrimDeviceSessions(ctx context.Context, account, device []byte, keep int32) error {
	return wrap("trim device sessions", s.q(ctx).TrimDeviceSessions(ctx, db.TrimDeviceSessionsParams{
		AccountID: account, DeviceID: device, Keep: keep,
	}))
}

func (s *Store) LockChannel(ctx context.Context, channel []byte) error {
	return wrap("lock channel", platform.LockXact(ctx, s.pool, "identity", "provision", channel))
}

func (s *Store) ProvisionState(ctx context.Context, channel []byte) (application.ProvisionChannelState, error) {
	row, err := s.q(ctx).ProvisionChannelState(ctx, channel)
	if err != nil {
		return application.ProvisionChannelState{}, wrap("provision channel state", err)
	}
	return application.ProvisionChannelState{
		Found: row.Messages > 0, Messages: int(row.Messages), LastSeq: int(row.LastSeq), Expires: row.ExpiresAt.Time,
	}, nil
}

func (s *Store) DeleteProvisionChannel(ctx context.Context, channel []byte) error {
	return wrap("delete provision channel", s.q(ctx).DeleteProvisionChannel(ctx, channel))
}

func (s *Store) AddProvisionMessage(ctx context.Context, channel []byte, seq int, message []byte, expires time.Time) error {
	return wrap("add provision message", s.q(ctx).AddProvisionMessage(ctx, db.AddProvisionMessageParams{
		ChannelID: channel, Seq: int32(min(max(seq, 0), math.MaxInt32)), Message: message, ExpiresAt: ts(expires),
	}))
}

func (s *Store) ProvisionUsage(ctx context.Context) (int64, error) {
	n, err := s.q(ctx).ProvisionUsage(ctx)
	return n, wrap("provision usage", err)
}

func (s *Store) ProvisionMessages(ctx context.Context, channel []byte, after int, now time.Time) ([]application.ProvisionMessage, error) {
	rows, err := s.q(ctx).ListProvisionMessages(ctx, db.ListProvisionMessagesParams{ChannelID: channel, Seq: int32(min(max(after, 0), math.MaxInt32)), ExpiresAt: ts(now)})
	if err != nil {
		return nil, wrap("list provision messages", err)
	}
	out := make([]application.ProvisionMessage, len(rows))
	for i, r := range rows {
		out[i] = application.ProvisionMessage{Seq: int(r.Seq), Message: r.Message}
	}
	return out, nil
}

func (s *Store) DeleteExpiredProvision(ctx context.Context, now time.Time) (int64, error) {
	n, err := s.q(ctx).DeleteExpiredProvisionMessages(ctx, ts(now))
	return n, wrap("delete expired provision messages", err)
}

func (s *Store) Links(ctx context.Context, id []byte, after int64) ([]chain.SignedLink, error) {
	rows, err := s.q(ctx).ListLinksAfter(ctx, db.ListLinksAfterParams{AccountID: id, Seq: after})
	if err != nil {
		return nil, wrap("list links", err)
	}
	links := make([]chain.SignedLink, len(rows))
	for i, r := range rows {
		links[i] = chain.SignedLink{Link: r.Link, Signer: r.Signer, Sig: r.Sig}
	}
	return links, nil
}

func (s *Store) AddLink(ctx context.Context, id []byte, seq uint64, l chain.SignedLink) error {
	q := s.q(ctx)
	err := q.AddLink(ctx, db.AddLinkParams{
		AccountID: id, Seq: dbSeq(seq), Link: l.Link, Signer: l.Signer, Sig: l.Sig,
	})
	if err != nil {
		return wrap("add link", err)
	}
	return wrap("set account head", q.SetAccountHead(ctx, db.SetAccountHeadParams{ID: id, HeadSeq: dbSeq(seq)}))
}

func (s *Store) EraseAccount(ctx context.Context, id []byte, now time.Time) (bool, error) {
	n, err := s.q(ctx).EraseAccount(ctx, db.EraseAccountParams{ID: id, ErasedAt: ts(now)})
	return n > 0, wrap("erase account", err)
}

func (s *Store) ClaimDevice(ctx context.Context, device, account []byte) ([]byte, error) {
	owner, err := s.q(ctx).ClaimDevice(ctx, db.ClaimDeviceParams{DeviceID: device, AccountID: account})
	return owner, wrap("claim device", err)
}

func (s *Store) DeviceOwner(ctx context.Context, device []byte) ([]byte, bool, error) {
	owner, err := s.q(ctx).DeviceOwner(ctx, device)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, false, nil
	}
	if err != nil {
		return nil, false, wrap("device owner", err)
	}
	return owner, true, nil
}

func (s *Store) DeleteDeviceOwners(ctx context.Context, account []byte) error {
	return wrap("delete device owners", s.q(ctx).DeleteDeviceOwners(ctx, account))
}

func (s *Store) AddNonce(ctx context.Context, nonce []byte, expires time.Time) error {
	return wrap("add nonce", s.q(ctx).AddNonce(ctx, db.AddNonceParams{Nonce: nonce, ExpiresAt: ts(expires)}))
}

func (s *Store) ConsumeNonce(ctx context.Context, nonce []byte, now time.Time) (bool, error) {
	n, err := s.q(ctx).ConsumeNonce(ctx, db.ConsumeNonceParams{Nonce: nonce, Now: ts(now)})
	return n > 0, wrap("consume nonce", err)
}

func (s *Store) AddSession(ctx context.Context, tokenHash, account, device []byte, expires time.Time, client application.Client) error {
	return wrap("add session", s.q(ctx).AddSession(ctx, db.AddSessionParams{
		TokenHash: tokenHash, AccountID: account, DeviceID: device, ExpiresAt: ts(expires),
		Platform: client.Platform, AppVersion: client.Version,
	}))
}

func (s *Store) Session(ctx context.Context, tokenHash []byte, now time.Time) ([]byte, []byte, time.Time, bool, error) {
	row, err := s.q(ctx).SessionByTokenHash(ctx, db.SessionByTokenHashParams{TokenHash: tokenHash, Now: ts(now)})
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil, time.Time{}, false, nil
	}
	if err != nil {
		return nil, nil, time.Time{}, false, wrap("session by token", err)
	}
	return row.AccountID, row.DeviceID, row.ExpiresAt.Time, true, nil
}

func (s *Store) DeleteDeviceSessions(ctx context.Context, account, device []byte) error {
	return wrap("delete device sessions", s.q(ctx).DeleteDeviceSessions(ctx, db.DeleteDeviceSessionsParams{AccountID: account, DeviceID: device}))
}

func (s *Store) DeleteAccountSessions(ctx context.Context, account []byte) error {
	return wrap("delete account sessions", s.q(ctx).DeleteAccountSessions(ctx, account))
}

func (s *Store) DeleteExpired(ctx context.Context, now time.Time) (int64, int64, error) {
	q := s.q(ctx)
	nonces, err := q.DeleteExpiredNonces(ctx, ts(now))
	if err != nil {
		return 0, 0, wrap("delete expired nonces", err)
	}
	sessions, err := q.DeleteExpiredSessions(ctx, ts(now))
	return nonces, sessions, wrap("delete expired sessions", err)
}

func (s *Store) LockNetwork(ctx context.Context, network string) error {
	return wrap("lock network", platform.LockXact(ctx, s.pool, "identity", "network", []byte(network)))
}

func (s *Store) BlockingRegistration(ctx context.Context, network, kind string, since time.Time, limit int) (time.Time, bool, error) {
	rows, err := s.q(ctx).BlockingRegistration(ctx, db.BlockingRegistrationParams{Network: network, Kind: kind, CreatedAt: ts(since), Skip: int64(limit - 1)})
	if err != nil || len(rows) == 0 {
		return time.Time{}, false, wrap("find blocking registration", err)
	}
	return rows[0].Time, true, nil
}

func (s *Store) AddRegistration(ctx context.Context, network, kind string, account []byte, at time.Time) error {
	return wrap("add registration", s.q(ctx).AddRegistration(ctx, db.AddRegistrationParams{Network: network, Kind: kind, AccountID: account, CreatedAt: ts(at)}))
}

func (s *Store) DeleteRegistrationsBefore(ctx context.Context, before time.Time) (int64, error) {
	n, err := s.q(ctx).DeleteRegistrationsBefore(ctx, ts(before))
	return n, wrap("delete registrations", err)
}

func wrap(what string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", what, err)
}
