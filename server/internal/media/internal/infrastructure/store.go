package infrastructure

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure/db"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Store keeps the media schema in Postgres; its queries join the transaction of ctx.
type Store struct {
	pool *pgxpool.Pool
}

func NewStore(pool *pgxpool.Pool) *Store {
	return &Store{pool: pool}
}

func (s *Store) q(ctx context.Context) *db.Queries {
	return db.New(platform.Querier(ctx, s.pool))
}

func ts(t time.Time) pgtype.Timestamptz {
	return pgtype.Timestamptz{Time: t, Valid: true}
}

func wrap(what string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", what, err)
}

func object(row db.MediaObject) domain.Object {
	return domain.Object{
		ID: row.ID, Owner: row.OwnerAccount, Device: row.OwnerDevice, Kind: domain.Kind(row.Kind), Size: row.Size,
		Rooms: row.Rooms, CreatedAt: row.CreatedAt.Time, ExpiresAt: row.ExpiresAt.Time,
		OpensFor: row.OpensFor, OpenedAt: row.OpenedAt.Time,
	}
}

func (s *Store) InsertObject(ctx context.Context, o domain.Object) error {
	return wrap("insert object", s.q(ctx).InsertObject(ctx, db.InsertObjectParams{
		ID: o.ID, OwnerAccount: o.Owner, OwnerDevice: o.Device, Kind: int32(o.Kind), Size: o.Size, Rooms: o.Rooms,
		CreatedAt: ts(o.CreatedAt), ExpiresAt: ts(o.ExpiresAt), OpensFor: o.OpensFor,
	}))
}

func (s *Store) OpenObject(ctx context.Context, id, answerer []byte, now time.Time) error {
	return wrap("open object", s.q(ctx).OpenObject(ctx, db.OpenObjectParams{ID: id, Answerer: answerer, OpenedAt: ts(now)}))
}

func (s *Store) Object(ctx context.Context, id []byte) (domain.Object, error) {
	row, err := s.q(ctx).GetObject(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return domain.Object{}, application.ErrNotFound
	}
	return object(row), wrap("get object", err)
}

func (s *Store) LockObject(ctx context.Context, id []byte) (domain.Object, error) {
	row, err := s.q(ctx).LockObject(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return domain.Object{}, application.ErrNotFound
	}
	return object(row), wrap("lock object", err)
}

func (s *Store) SetExpiry(ctx context.Context, id []byte, expiresAt time.Time) error {
	return wrap("set expiry", s.q(ctx).SetObjectExpiry(ctx, db.SetObjectExpiryParams{ID: id, ExpiresAt: ts(expiresAt)}))
}

func (s *Store) SetRooms(ctx context.Context, id []byte, rooms [][]byte) error {
	return wrap("set rooms", s.q(ctx).SetObjectRooms(ctx, db.SetObjectRoomsParams{ID: id, Rooms: rooms}))
}

func (s *Store) DeleteObject(ctx context.Context, id []byte) (int64, bool, error) {
	size, err := s.q(ctx).DeleteObject(ctx, id)
	if errors.Is(err, pgx.ErrNoRows) {
		return 0, false, nil
	}
	return size, err == nil, wrap("delete object", err)
}

func (s *Store) ExpiredObjects(ctx context.Context, now time.Time, after []byte, limit int32) ([]application.Ref, error) {
	rows, err := s.q(ctx).ListExpiredObjects(ctx, db.ListExpiredObjectsParams{ExpiresAt: ts(now), ID: after, Limit: limit})
	if err != nil {
		return nil, wrap("list expired objects", err)
	}
	refs := make([]application.Ref, len(rows))
	for i, r := range rows {
		refs[i] = application.Ref{ID: r.ID, Owner: r.OwnerAccount}
	}
	return refs, nil
}

func (s *Store) ExpireObjectsOf(ctx context.Context, account []byte, now time.Time) error {
	return wrap("expire objects", s.q(ctx).ExpireObjectsOf(ctx, db.ExpireObjectsOfParams{Account: account, Now: ts(now)}))
}

func (s *Store) ObjectsInRoomOf(ctx context.Context, account, room []byte, postedBy time.Time) ([]domain.Object, error) {
	rows, err := s.q(ctx).ListObjectsInRoomOf(ctx, db.ListObjectsInRoomOfParams{Account: account, Room: room, PostedBy: ts(postedBy)})
	if err != nil {
		return nil, wrap("list objects in room", err)
	}
	out := make([]domain.Object, len(rows))
	for i, r := range rows {
		out[i] = object(r)
	}
	return out, nil
}

func (s *Store) Reserve(ctx context.Context, u application.Upload, now time.Time) error {
	d := u.Declaration
	return wrap("reserve upload", s.q(ctx).InsertUpload(ctx, db.InsertUploadParams{
		ID: u.ID, OwnerAccount: u.Owner, OwnerDevice: u.Device, Kind: int32(d.Kind), Size: d.Size, Rooms: d.Rooms,
		TtlSeconds: int64(d.TTL / time.Second), CreatedAt: ts(now), Token: u.Token,
		OpensFor: d.Gate.OpensFor, Answers: d.Gate.Answers,
	}))
}

func (s *Store) Upload(ctx context.Context, id []byte) (application.Upload, error) {
	row, err := s.q(ctx).GetUpload(ctx, id)
	return uploadOf(row, err)
}

func (s *Store) UploadByToken(ctx context.Context, account, token []byte) (application.Upload, error) {
	row, err := s.q(ctx).GetUploadByToken(ctx, db.GetUploadByTokenParams{OwnerAccount: account, Token: token})
	return uploadOf(row, err)
}

func uploadOf(row db.MediaUpload, err error) (application.Upload, error) {
	if errors.Is(err, pgx.ErrNoRows) {
		return application.Upload{}, application.ErrUploadNotFound
	}
	if err != nil {
		return application.Upload{}, wrap("get upload", err)
	}
	return application.Upload{
		ID: row.ID, Owner: row.OwnerAccount, Device: row.OwnerDevice, Token: row.Token, CreatedAt: row.CreatedAt.Time,
		TouchedAt: row.TouchedAt.Time, FinishedAt: row.FinishedAt.Time,
		Declaration: domain.Declaration{
			Kind: domain.Kind(row.Kind), Rooms: row.Rooms, TTL: time.Duration(row.TtlSeconds) * time.Second, Size: row.Size,
			Gate: domain.Gate{OpensFor: row.OpensFor, Answers: row.Answers},
		},
	}, nil
}

func (s *Store) Release(ctx context.Context, id []byte) error {
	_, err := s.q(ctx).DeleteUpload(ctx, id)
	return wrap("release upload", err)
}

func (s *Store) Close(ctx context.Context, id []byte) error {
	return wrap("close upload", s.q(ctx).CloseUpload(ctx, id))
}

func (s *Store) Touch(ctx context.Context, id []byte, now time.Time) error {
	return wrap("touch upload", s.q(ctx).TouchUpload(ctx, db.TouchUploadParams{ID: id, TouchedAt: ts(now)}))
}

func (s *Store) Finish(ctx context.Context, id []byte, now time.Time) error {
	n, err := s.q(ctx).FinishUpload(ctx, db.FinishUploadParams{ID: id, FinishedAt: ts(now)})
	if err == nil && n == 0 {
		return application.ErrUploadNotFound
	}
	return wrap("finish upload", err)
}

func (s *Store) FinishedUploads(ctx context.Context, finishedBefore time.Time, after []byte, limit int32) ([]application.Ref, error) {
	rows, err := s.q(ctx).ListFinishedUploads(ctx, db.ListFinishedUploadsParams{FinishedAt: ts(finishedBefore), ID: after, Limit: limit})
	if err != nil {
		return nil, wrap("list finished uploads", err)
	}
	refs := make([]application.Ref, len(rows))
	for i, r := range rows {
		refs[i] = application.Ref{ID: r.ID, Owner: r.OwnerAccount}
	}
	return refs, nil
}

func (s *Store) OpenUploads(ctx context.Context, account []byte) (int64, error) {
	n, err := s.q(ctx).CountOpenUploads(ctx, account)
	return n, wrap("count open uploads", err)
}

func (s *Store) StaleUploads(ctx context.Context, touchedBefore time.Time, after []byte, limit int32) ([]application.Ref, error) {
	rows, err := s.q(ctx).ListStaleUploads(ctx, db.ListStaleUploadsParams{TouchedAt: ts(touchedBefore), ID: after, Limit: limit})
	if err != nil {
		return nil, wrap("list stale uploads", err)
	}
	refs := make([]application.Ref, len(rows))
	for i, r := range rows {
		refs[i] = application.Ref{ID: r.ID, Owner: r.OwnerAccount}
	}
	return refs, nil
}

func (s *Store) CloseUploadsCreatedBefore(ctx context.Context, createdBefore time.Time) error {
	return wrap("close old uploads", s.q(ctx).CloseUploadsCreatedBefore(ctx, ts(createdBefore)))
}

func (s *Store) CloseUploadsOf(ctx context.Context, account []byte) error {
	return wrap("close uploads", s.q(ctx).CloseUploadsOf(ctx, account))
}

func (s *Store) UsedBytes(ctx context.Context, account []byte) (domain.Usage, error) {
	row, err := s.q(ctx).UsedBytesOf(ctx, db.UsedBytesOfParams{Account: account, MinCharge: domain.MinCharge, PictureKind: int32(domain.KindPicture)})
	return domain.Usage{Expiring: row.Expiring, Pictures: row.Pictures, Closed: row.Closed}, wrap("used bytes", err)
}

func (s *Store) LockAccount(ctx context.Context, account []byte) error {
	return wrap("lock account", platform.LockXact(ctx, s.pool, "media", "account", account))
}

func (s *Store) LockTotal(ctx context.Context) error {
	return wrap("lock total", platform.LockXact(ctx, s.pool, "media", "total", nil))
}

func (s *Store) UsedBytesTotal(ctx context.Context) (int64, error) {
	n, err := s.q(ctx).UsedBytesTotal(ctx, domain.MinCharge)
	return n, wrap("used bytes total", err)
}

func (s *Store) StoredBytesTotal(ctx context.Context) (int64, error) {
	n, err := s.q(ctx).StoredBytesTotal(ctx)
	return n, wrap("stored bytes total", err)
}
