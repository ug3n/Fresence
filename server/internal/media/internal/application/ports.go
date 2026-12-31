package application

import (
	"context"
	"errors"
	"io"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
)

var (
	ErrNotFound       = errors.New("media not found")
	ErrUploadNotFound = errors.New("upload not found")
	ErrTokenInUse     = errors.New("an upload with this token exists")
	ErrUploadBusy     = errors.New("another request holds the upload")
	ErrNotMember      = errors.New("not a member of every named room")
	ErrBlobNotFound   = errors.New("object bytes not found")
	ErrRangeInvalid   = errors.New("range not satisfiable")
)

// Members is what media asks rooms.
type Members interface {
	IsMember(ctx context.Context, room, account []byte) (bool, error)
}

// Ref names an object or an upload with its owner.
type Ref struct {
	ID    []byte
	Owner []byte
}

// Upload is the reservation of an upload: what it declared, when it last moved, and when it finished.
// A finished reservation stays for FinishedRetention so its creator can still ask for the media id.
type Upload struct {
	ID          []byte
	Owner       []byte
	Device      []byte
	Token       []byte
	Declaration domain.Declaration
	CreatedAt   time.Time
	TouchedAt   time.Time
	FinishedAt  time.Time
}

func (u Upload) Finished() bool { return !u.FinishedAt.IsZero() }

// Closed tells a reservation that was ended without becoming an object; the store dates it at the Unix epoch.
func (u Upload) Closed() bool { return u.FinishedAt.Equal(time.Unix(0, 0)) }

type ObjectStore interface {
	InsertObject(ctx context.Context, o domain.Object) error
	Object(ctx context.Context, id []byte) (domain.Object, error)
	// LockObject loads an object under a row lock.
	LockObject(ctx context.Context, id []byte) (domain.Object, error)
	SetExpiry(ctx context.Context, id []byte, expiresAt time.Time) error
	SetRooms(ctx context.Context, id []byte, rooms [][]byte) error
	// OpenObject opens an object that waits for the answerer; one that is gone or already open is left as is.
	OpenObject(ctx context.Context, id, answerer []byte, now time.Time) error
	// DeleteObject returns the size of the deleted object, and false when the row was already gone.
	DeleteObject(ctx context.Context, id []byte) (int64, bool, error)
	ExpiredObjects(ctx context.Context, now time.Time, after []byte, limit int32) ([]Ref, error)
	// ExpireObjectsOf ends the lifetime of an account's objects at now: they are served no more and the janitor
	// removes them.
	ExpireObjectsOf(ctx context.Context, account []byte, now time.Time) error
	// ObjectsInRoomOf locks and returns the objects of an owner that name a room and were created by postedBy.
	ObjectsInRoomOf(ctx context.Context, account, room []byte, postedBy time.Time) ([]domain.Object, error)
	StoredBytesTotal(ctx context.Context) (int64, error)
}

type UploadStore interface {
	Reserve(ctx context.Context, u Upload, now time.Time) error
	Upload(ctx context.Context, id []byte) (Upload, error)
	UploadByToken(ctx context.Context, account, token []byte) (Upload, error)
	Release(ctx context.Context, id []byte) error
	// Close ends an unfinished reservation as CloseUploadsOf does and frees its token; any other is left as is.
	Close(ctx context.Context, id []byte) error
	Touch(ctx context.Context, id []byte, now time.Time) error
	// Finish marks a reservation finished; it stops counting against the quota and the open upload limit. A
	// reservation that is gone or already finished is ErrUploadNotFound.
	Finish(ctx context.Context, id []byte, now time.Time) error
	// StaleUploads lists unfinished uploads untouched since the given time.
	StaleUploads(ctx context.Context, touchedBefore time.Time, after []byte, limit int32) ([]Ref, error)
	FinishedUploads(ctx context.Context, finishedBefore time.Time, after []byte, limit int32) ([]Ref, error)
	// CloseUploadsCreatedBefore ends the unfinished reservations made by the given time, however active.
	CloseUploadsCreatedBefore(ctx context.Context, createdBefore time.Time) error
	// CloseUploadsOf marks every reservation of an account finished long ago: none can finish any more and the
	// janitor discards its parts.
	CloseUploadsOf(ctx context.Context, account []byte) error
	UsedBytes(ctx context.Context, account []byte) (domain.Usage, error)
	// UsedBytesTotal is domain.Usage.Held of all accounts together.
	UsedBytesTotal(ctx context.Context) (int64, error)
	OpenUploads(ctx context.Context, account []byte) (int64, error)
}

// UploadLocks is the lease on one upload that tus requests and the janitor take, whichever replica they run on.
// The janitor also holds one for its sweep, so one replica sweeps at a time.
type UploadLocks interface {
	// TryLock takes the lease at once or reports ok false when someone holds it.
	TryLock(ctx context.Context, id []byte) (unlock func() error, ok bool, err error)
	// Interrupt asks the holder of a lease to let go of it.
	Interrupt(ctx context.Context, id []byte) error
	// Purge forgets leases whose holders vanished.
	Purge(ctx context.Context) error
}

type LockStore interface {
	// LockAccount serializes the quota checks of one account until the transaction ends.
	LockAccount(ctx context.Context, account []byte) error
	// LockTotal serializes the checks of the cap on all accounts until the transaction ends.
	LockTotal(ctx context.Context) error
}

type Store interface {
	ObjectStore
	UploadStore
	LockStore
}

// Blob is the bytes of an object or of a range of it.
type Blob struct {
	Body         io.ReadCloser
	Length       int64
	ContentRange string
}

type Blobs interface {
	// Delete removes an object and what tus left of its upload; a missing key is not an error.
	Delete(ctx context.Context, id []byte) error
	// Discard aborts an unfinished upload and removes its parts.
	Discard(ctx context.Context, id []byte) error
	// Size is how many bytes the storage holds for an upload: the object, its parts and the incomplete part.
	Size(ctx context.Context, id []byte) (int64, error)
	// ObjectSize is the length of the object alone; a missing one is ErrBlobNotFound.
	ObjectSize(ctx context.Context, id []byte) (int64, error)
	// Forget removes what tus keeps about an upload beside the object.
	Forget(ctx context.Context, id []byte) error
	// Keep copies a finished upload to where the bucket lifecycle does not reach.
	Keep(ctx context.Context, id []byte) error
	// DropUploaded removes what Keep copied from.
	DropUploaded(ctx context.Context, id []byte) error
	// Open streams the object, or the part of it named by an HTTP Range header value; a missing object is
	// ErrBlobNotFound.
	Open(ctx context.Context, id []byte, kind domain.Kind, byteRange string) (Blob, error)
}
