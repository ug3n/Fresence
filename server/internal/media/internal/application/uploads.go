package application

import (
	"bytes"
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/events"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const idBytes = 16

type Caller struct {
	Account []byte
	Device  []byte
}

// Uploads decides which tus uploads may start, belong to whom, and what a finished one becomes.
type Uploads struct {
	store   Store
	janitor *Lifecycle
	members Members
	devices platform.SessionDevices
	tx      platform.TxManager
	outbox  platform.Outbox
	clock   platform.Clock
	tiers   *platform.TierGate
	// totalLimit caps the media of all accounts together; zero is no cap.
	totalLimit int64
	freed      *Freed
	creations  *Creations
	calls      uploadCalls
}

// TakeCall spends one request about an unfinished upload of the account, or returns how long it has to wait.
func (u *Uploads) TakeCall(account []byte) time.Duration {
	return u.calls.take(account)
}

func NewUploads(store Store, janitor *Lifecycle, members Members, devices platform.SessionDevices, tx platform.TxManager, outbox platform.Outbox, clock platform.Clock, tiers *platform.TierGate, settings Settings, freed *Freed, creations *Creations) *Uploads {
	return &Uploads{store: store, janitor: janitor, members: members, devices: devices, tx: tx, outbox: outbox, clock: clock, tiers: tiers, totalLimit: settings.TotalLimit, freed: freed, creations: creations, calls: newUploadCalls(clock)}
}

// Begin reserves quota for an upload the caller declares and returns the id of the object it will become.
func (u *Uploads) Begin(ctx context.Context, caller Caller, declared domain.Declaration, token []byte) ([]byte, error) {
	declaration, err := declared.Checked()
	if err != nil {
		return nil, fmt.Errorf("declare upload: %w", err)
	}
	limits, err := u.limitsOf(ctx, caller.Account)
	if err != nil {
		return nil, err
	}
	if err := checkMemberOfAll(ctx, u.members, caller.Account, declaration.Rooms); err != nil {
		return nil, err
	}
	if err := u.checkGate(ctx, caller.Account, declaration); err != nil {
		return nil, err
	}
	id := make([]byte, idBytes)
	if _, err := rand.Read(id); err != nil {
		return nil, fmt.Errorf("generate id: %w", err)
	}
	err = u.tx.InTx(ctx, func(ctx context.Context) error {
		if err := u.lockUploader(ctx, caller); err != nil {
			return err
		}
		if err := u.checkTokenFree(ctx, caller.Account, token); err != nil {
			return err
		}
		open, err := u.store.OpenUploads(ctx, caller.Account)
		if err != nil {
			return fmt.Errorf("count open uploads: %w", err)
		}
		if err := domain.CheckOpenUploads(open, limits.MaxOpenUploads); err != nil {
			return fmt.Errorf("start upload: %w", err)
		}
		used, err := u.store.UsedBytes(ctx, caller.Account)
		if err != nil {
			return fmt.Errorf("used bytes: %w", err)
		}
		if err := used.CheckQuota(declaration, limits.MediaAccountQuota); err != nil {
			return fmt.Errorf("start upload: %w", err)
		}
		if err := u.creations.Admit(caller.Account); err != nil {
			return fmt.Errorf("start upload: %w", err)
		}
		if err := u.checkTotal(ctx, caller.Account, used.Held(), declaration.Size); err != nil {
			return err
		}
		upload := Upload{ID: id, Owner: caller.Account, Device: caller.Device, Token: token, Declaration: declaration}
		return u.store.Reserve(ctx, upload, u.clock.Now())
	})
	if err != nil {
		return nil, fmt.Errorf("begin upload: %w", err)
	}
	return id, nil
}

func checkMemberOfAll(ctx context.Context, members Members, account []byte, rooms [][]byte) error {
	for _, room := range rooms {
		member, err := members.IsMember(ctx, room, account)
		if err != nil {
			return fmt.Errorf("check membership: %w", err)
		}
		if !member {
			return ErrNotMember
		}
	}
	return nil
}

func (u *Uploads) checkGate(ctx context.Context, caller []byte, d domain.Declaration) error {
	if d.Gate.OpensFor != nil {
		member, err := u.members.IsMember(ctx, d.Rooms[0], d.Gate.OpensFor)
		if err != nil {
			return fmt.Errorf("check membership to open for: %w", err)
		}
		if !member {
			return domain.ErrGate
		}
	}
	if d.Gate.Answers == nil {
		return nil
	}
	object, err := u.store.Object(ctx, d.Gate.Answers)
	if errors.Is(err, ErrNotFound) {
		return domain.ErrGate
	}
	if err != nil {
		return fmt.Errorf("find answered object: %w", err)
	}
	if err := object.CheckAnswer(caller, d.Gate.AnswersOwner, d.Rooms[0], u.clock.Now()); err != nil {
		return fmt.Errorf("answer object: %w", err)
	}
	return nil
}

func (u *Uploads) lockUploader(ctx context.Context, caller Caller) error {
	if err := platform.CheckSession(ctx, u.devices, caller.Account, caller.Device); err != nil {
		return fmt.Errorf("uploader: %w", err)
	}
	if err := u.store.LockAccount(ctx, caller.Account); err != nil {
		return fmt.Errorf("lock account: %w", err)
	}
	return nil
}

// checkTotal runs after the account lock in every transaction, so the two locks cannot deadlock. The share is not
// clamped to the quota: removed bytes count only here, and a replacement at a full quota goes through. They are read
// after the rows, so a removal that commits in between is not missed.
func (u *Uploads) checkTotal(ctx context.Context, account []byte, held, size int64) error {
	if u.totalLimit == 0 {
		return nil
	}
	if err := u.store.LockTotal(ctx); err != nil {
		return fmt.Errorf("lock total: %w", err)
	}
	total, err := u.store.UsedBytesTotal(ctx)
	if err != nil {
		return fmt.Errorf("used bytes total: %w", err)
	}
	own, removed := u.freed.bytes(account)
	if err := domain.CheckServerShare(held+own, size, platform.FairShare(u.totalLimit, u.totalLimit, total+removed)); err != nil {
		return fmt.Errorf("start upload: %w", err)
	}
	return nil
}

// limitsOf refuses an account whose tier has no media at all before any row is read.
func (u *Uploads) limitsOf(ctx context.Context, account []byte) (platform.Limits, error) {
	limits, _ := u.tiers.Limits(ctx, account)
	if limits.MediaAccountQuota == 0 || limits.MaxOpenUploads == 0 {
		return platform.Limits{}, u.tiers.Refuse(platform.LimitMediaUpload)
	}
	return limits, nil
}

func (u *Uploads) checkTokenFree(ctx context.Context, account, token []byte) error {
	if len(token) == 0 {
		return nil
	}
	_, err := u.store.UploadByToken(ctx, account, token)
	switch {
	case err == nil:
		return ErrTokenInUse
	case errors.Is(err, ErrUploadNotFound):
		return nil
	}
	return fmt.Errorf("find upload by token: %w", err)
}

// Authorize lets only the creator of an upload reach it.
func (u *Uploads) Authorize(ctx context.Context, account, id []byte) (Upload, error) {
	upload, err := u.store.Upload(ctx, id)
	if err != nil {
		return Upload{}, fmt.Errorf("find upload: %w", err)
	}
	if !bytes.Equal(upload.Owner, account) || upload.Closed() {
		return Upload{}, ErrUploadNotFound
	}
	return upload, nil
}

// DiscardByToken drops the unfinished upload the account created with the token, which a client that crashed
// before it stored the upload's location can no longer name. An upload of someone else, a finished one and a
// missing one are all ErrUploadNotFound.
func (u *Uploads) DiscardByToken(ctx context.Context, account, token []byte) error {
	upload, err := u.store.UploadByToken(ctx, account, token)
	if err != nil {
		return fmt.Errorf("find upload by token: %w", err)
	}
	if upload.Finished() {
		return ErrUploadNotFound
	}
	return u.Abandon(ctx, upload.ID)
}

// Abandon closes an unfinished upload and leaves its bytes to the janitor: a request may still be writing them.
func (u *Uploads) Abandon(ctx context.Context, id []byte) error {
	if err := u.store.Close(ctx, id); err != nil {
		return fmt.Errorf("close upload: %w", err)
	}
	u.janitor.wakeJanitor()
	return nil
}

// Terminate is Abandon for a caller that deletes the received bytes itself right after: the janitor finds none.
func (u *Uploads) Terminate(ctx context.Context, owner, id []byte, received int64) error {
	if err := u.Abandon(ctx, id); err != nil {
		return err
	}
	u.freed.add(owner, received)
	return nil
}

// Touch counts a moment as activity of an unfinished upload.
func (u *Uploads) Touch(ctx context.Context, id []byte) error {
	if err := u.store.Touch(ctx, id, u.clock.Now()); err != nil {
		return fmt.Errorf("touch upload: %w", err)
	}
	return nil
}

// FinishStranded finishes an upload whose bytes are all in and whose reservation is unfinished: the answer to the
// completion was lost, or Finish failed after it. Without the object nothing can finish it, so it is abandoned
// and ErrUploadNotFound.
func (u *Uploads) FinishStranded(ctx context.Context, caller Caller, id []byte) (Upload, error) {
	unlock, held, err := u.janitor.locks.TryLock(ctx, id)
	if err != nil {
		return Upload{}, fmt.Errorf("take upload lease: %w", err)
	}
	if !held {
		return Upload{}, ErrUploadBusy
	}
	defer u.janitor.release(ctx, id, unlock)
	upload, err := u.Authorize(ctx, caller.Account, id)
	if err != nil || upload.Finished() {
		return upload, err
	}
	size, err := u.janitor.blobs.ObjectSize(ctx, id)
	if err != nil && !errors.Is(err, ErrBlobNotFound) {
		return Upload{}, fmt.Errorf("size of object: %w", err)
	}
	if err != nil || size != upload.Declaration.Size {
		if err := u.Abandon(ctx, id); err != nil {
			return Upload{}, err
		}
		return Upload{}, ErrUploadNotFound
	}
	return upload, u.Finish(ctx, caller, id)
}

// Finish turns a completed upload into an object and publishes it.
func (u *Uploads) Finish(ctx context.Context, caller Caller, id []byte) error {
	picture, err := u.keepPicture(ctx, id)
	if err != nil {
		return err
	}
	err = u.tx.InTx(ctx, func(ctx context.Context) error {
		if err := platform.CheckSession(ctx, u.devices, caller.Account, caller.Device); err != nil {
			return fmt.Errorf("uploader: %w", err)
		}
		upload, err := u.store.Upload(ctx, id)
		if err != nil {
			return fmt.Errorf("find upload: %w", err)
		}
		now := u.clock.Now()
		if err := u.store.Finish(ctx, id, now); err != nil {
			return fmt.Errorf("finish reservation: %w", err)
		}
		d := upload.Declaration
		object := domain.Object{
			ID: id, Owner: upload.Owner, Device: upload.Device, Kind: d.Kind, Size: d.Size, Rooms: d.Rooms,
			CreatedAt: now, ExpiresAt: d.ExpiresAt(now), OpensFor: d.Gate.OpensFor,
		}
		if err := u.store.InsertObject(ctx, object); err != nil {
			return fmt.Errorf("insert object: %w", err)
		}
		if d.Gate.Answers != nil {
			if err := u.store.OpenObject(ctx, d.Gate.Answers, upload.Owner, now); err != nil {
				return fmt.Errorf("open answered object: %w", err)
			}
		}
		stored := &events.MediaStored{MediaId: id, AccountId: upload.Owner, Kind: protoKind(d.Kind), GroupIds: d.Rooms}
		if err := u.outbox.Add(ctx, events.SubjectMediaStored, stored); err != nil {
			return fmt.Errorf("publish stored: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("finish upload: %w", err)
	}
	u.janitor.forgetUploadState(context.WithoutCancel(ctx), id)
	if picture {
		u.janitor.dropUploadedCopy(context.WithoutCancel(ctx), id)
	}
	return nil
}

// keepPicture moves the bytes of a picture out of reach of the bucket lifecycle before its object exists.
func (u *Uploads) keepPicture(ctx context.Context, id []byte) (bool, error) {
	upload, err := u.store.Upload(ctx, id)
	if err != nil {
		return false, fmt.Errorf("finish upload: find upload: %w", err)
	}
	if upload.Finished() || upload.Declaration.Kind != domain.KindPicture {
		return false, nil
	}
	if err := u.janitor.blobs.Keep(ctx, id); err != nil {
		return false, fmt.Errorf("finish upload: keep picture: %w", err)
	}
	return true, nil
}
