package application

import (
	"context"
	"encoding/hex"
	"fmt"
	"net/url"
	"strconv"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/events"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Settings carries what media needs from the config: the origin download URLs point at, the secret
// they are signed with and the cap on the media of all accounts, zero for none.
type Settings struct {
	Origin     string
	URLSecret  []byte
	TotalLimit int64
}

// Media serves reads and the owner's changes of stored objects.
type Media struct {
	store    Store
	blobs    Blobs
	members  Members
	tx       platform.TxManager
	outbox   platform.Outbox
	clock    platform.Clock
	signer   domain.Signer
	settings Settings
	freed    *Freed
}

func NewMedia(store Store, blobs Blobs, members Members, tx platform.TxManager, outbox platform.Outbox, clock platform.Clock, settings Settings, freed *Freed) *Media {
	return &Media{
		store: store, blobs: blobs, members: members, tx: tx, outbox: outbox, clock: clock,
		signer: domain.NewSigner(settings.URLSecret), settings: settings, freed: freed,
	}
}

// URL is where the bytes of an object can be fetched until Expires.
type URL struct {
	Value   string
	Expires time.Time
}

// Get issues a download URL to a member of a room of the object whose owner is still in that room.
// Whatever the reason for a refusal, the caller learns only that the object is not found.
func (m *Media) Get(ctx context.Context, caller, id []byte) (URL, error) {
	object, err := m.store.Object(ctx, id)
	if err != nil {
		return URL{}, fmt.Errorf("find object: %w", err)
	}
	now := m.clock.Now()
	if !object.Live(now) {
		return URL{}, ErrNotFound
	}
	allowed, err := m.mayRead(ctx, object, caller)
	if err != nil {
		return URL{}, err
	}
	if !allowed {
		return URL{}, ErrNotFound
	}
	exp := now.Add(domain.URLLifetime)
	q := url.Values{"exp": {strconv.FormatInt(exp.Unix(), 10)}, "sig": {m.signer.Sign(id, exp)}}
	return URL{Value: m.settings.Origin + "/media/objects/" + hex.EncodeToString(id) + "?" + q.Encode(), Expires: exp}, nil
}

func (m *Media) mayRead(ctx context.Context, o domain.Object, caller []byte) (bool, error) {
	if o.ClosedTo(caller) {
		return false, nil
	}
	if o.Kind == domain.KindPicture && o.OwnedBy(caller) {
		return true, nil
	}
	for _, room := range o.Rooms {
		ownerIn, err := m.members.IsMember(ctx, room, o.Owner)
		if err != nil {
			return false, fmt.Errorf("check owner membership: %w", err)
		}
		if !ownerIn {
			continue
		}
		callerIn, err := m.members.IsMember(ctx, room, caller)
		if err != nil {
			return false, fmt.Errorf("check caller membership: %w", err)
		}
		if callerIn {
			return true, nil
		}
	}
	return false, nil
}

// Open verifies a download URL and streams the object or a range of it.
func (m *Media) Open(ctx context.Context, id []byte, exp int64, sig, byteRange string) (Blob, error) {
	object, err := m.signed(ctx, id, exp, sig)
	if err != nil {
		return Blob{}, err
	}
	blob, err := m.blobs.Open(ctx, id, object.Kind, byteRange)
	if err != nil {
		return Blob{}, fmt.Errorf("open object: %w", err)
	}
	return blob, nil
}

// Size is the length of the live object a signed URL names, answered without a bucket call.
func (m *Media) Size(ctx context.Context, id []byte, exp int64, sig string) (int64, error) {
	object, err := m.signed(ctx, id, exp, sig)
	return object.Size, err
}

func (m *Media) signed(ctx context.Context, id []byte, exp int64, sig string) (domain.Object, error) {
	now := m.clock.Now()
	if err := m.signer.Verify(id, exp, sig, now); err != nil {
		return domain.Object{}, fmt.Errorf("verify url: %w", err)
	}
	object, err := m.store.Object(ctx, id)
	if err != nil {
		return domain.Object{}, fmt.Errorf("find object: %w", err)
	}
	if !object.Live(now) {
		return domain.Object{}, ErrNotFound
	}
	return object, nil
}

// SetRooms replaces the rooms whose members may read a tile picture of the caller.
func (m *Media) SetRooms(ctx context.Context, caller, id []byte, rooms [][]byte) error {
	err := m.tx.InTx(ctx, func(ctx context.Context) error {
		object, err := m.ownedObject(ctx, caller, id)
		if err != nil {
			return err
		}
		if !object.Live(m.clock.Now()) {
			return ErrNotFound
		}
		if object.Kind != domain.KindPicture {
			return domain.ErrNotPicture
		}
		named, err := domain.PictureRooms(rooms)
		if err != nil {
			return fmt.Errorf("name rooms: %w", err)
		}
		if err := checkMemberOfAll(ctx, m.members, caller, named); err != nil {
			return err
		}
		if err := m.store.SetRooms(ctx, id, named); err != nil {
			return fmt.Errorf("set rooms: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("set media rooms: %w", err)
	}
	return nil
}

// SetTTL gives an object of the caller a lifetime counted from now.
func (m *Media) SetTTL(ctx context.Context, caller, id []byte, ttl time.Duration) (time.Time, error) {
	var expires time.Time
	err := m.tx.InTx(ctx, func(ctx context.Context) error {
		object, err := m.ownedObject(ctx, caller, id)
		if err != nil {
			return err
		}
		now := m.clock.Now()
		if !object.Live(now) {
			return ErrNotFound
		}
		changed, err := object.WithTTL(now, ttl)
		if err != nil {
			return fmt.Errorf("set lifetime: %w", err)
		}
		expires = changed.ExpiresAt
		if err := m.store.SetExpiry(ctx, id, expires); err != nil {
			return fmt.Errorf("set expiry: %w", err)
		}
		return nil
	})
	if err != nil {
		return time.Time{}, fmt.Errorf("set media ttl: %w", err)
	}
	return expires, nil
}

// Delete removes an object of the caller and its bytes at once.
func (m *Media) Delete(ctx context.Context, caller, id []byte) error {
	object, err := m.store.Object(ctx, id)
	if err != nil {
		return fmt.Errorf("find object: %w", err)
	}
	if !object.OwnedBy(caller) {
		return m.refuseNonOwner(ctx, object, caller)
	}
	return removeObject(ctx, m.blobs, m.store, m.tx, m.outbox, m.freed, Ref{ID: id, Owner: object.Owner})
}

func (m *Media) ownedObject(ctx context.Context, caller, id []byte) (domain.Object, error) {
	object, err := m.store.LockObject(ctx, id)
	if err != nil {
		return domain.Object{}, fmt.Errorf("lock object: %w", err)
	}
	if !object.OwnedBy(caller) {
		return domain.Object{}, m.refuseNonOwner(ctx, object, caller)
	}
	return object, nil
}

// refuseNonOwner tells a reader of the object that only the owner changes it, and anyone else that it is
// not found, as Get does.
func (m *Media) refuseNonOwner(ctx context.Context, o domain.Object, caller []byte) error {
	readable, err := m.mayRead(ctx, o, caller)
	if err != nil {
		return err
	}
	if readable {
		return domain.ErrNotOwner
	}
	return ErrNotFound
}

// removeObject deletes the bytes first and the row second, so a failure between them leaves a row that a
// retry or the janitor finishes.
func removeObject(ctx context.Context, blobs Blobs, store ObjectStore, tx platform.TxManager, outbox platform.Outbox, freed *Freed, ref Ref) error {
	if err := blobs.Delete(ctx, ref.ID); err != nil {
		return fmt.Errorf("delete bytes: %w", err)
	}
	err := tx.InTx(ctx, func(ctx context.Context) error {
		size, found, err := store.DeleteObject(ctx, ref.ID)
		if err != nil {
			return fmt.Errorf("delete row: %w", err)
		}
		if !found {
			return nil
		}
		platform.AfterCommit(ctx, func() { freed.add(ref.Owner, size) })
		deleted := &events.MediaDeleted{MediaId: ref.ID, AccountId: ref.Owner}
		if err := outbox.Add(ctx, events.SubjectMediaDeleted, deleted); err != nil {
			return fmt.Errorf("publish deleted: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("delete object: %w", err)
	}
	return nil
}

func protoKind(k domain.Kind) events.Kind {
	switch k {
	case domain.KindPhoto:
		return events.KindPhoto
	case domain.KindClip:
		return events.KindClip
	case domain.KindPicture:
		return events.KindPicture
	}
	return events.KindUnspecified
}

// TotalStoredBytes is the size of every stored object, for usage numbers.
func (m *Media) TotalStoredBytes(ctx context.Context) (int64, error) {
	n, err := m.store.StoredBytesTotal(ctx)
	if err != nil {
		return 0, fmt.Errorf("total stored bytes: %w", err)
	}
	return n, nil
}
