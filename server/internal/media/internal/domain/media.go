package domain

import (
	"bytes"
	"errors"
	"slices"
	"strconv"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	MaxTTL         = protocol.MaxPhotoTTL
	MaxObjectBytes = protocol.MaxBlobBytes
	MaxRooms       = 50

	MaxPictureBytes = 1 << 20
	PictureQuota    = 16 << 20
	// MinCharge is what a smaller object counts in the quota of its account and in the cap of the server.
	MinCharge = 64 << 10
	// An account may create UploadBurst uploads at once, then one per UploadEvery.
	UploadBurst = 100
	UploadEvery = 10 * time.Second
	// DailyUploads is how many uploads all accounts together create in 24 hours.
	DailyUploads = 20_000
	// An account may send UploadCallBurst requests about its unfinished uploads at once, then one per UploadCallEvery.
	UploadCallBurst = 200
	UploadCallEvery = 5 * time.Second
	// All accounts together may send AllUploadCallBurst such requests at once, then ten for each of DailyUploads a day.
	AllUploadCallBurst = 2000
	AllUploadCallEvery = 24 * time.Hour / (10 * DailyUploads)
	// FreedKept is how long removed bytes count against the total cap. Garage, the storage of the deploy, keeps a
	// block for 10 minutes after its last reference went.
	FreedKept = 15 * time.Minute
)

// Charge is what an object of this size counts in quotas and caps.
func Charge(size int64) int64 {
	return max(size, MinCharge)
}

// NoEnd is the expiry of an object that stays until its owner deletes it.
var NoEnd = time.Date(9999, time.January, 1, 0, 0, 0, 0, time.UTC)

var (
	ErrKind            = errors.New("kind must be photo, clip or picture")
	ErrNotPicture      = errors.New("only a tile picture has its rooms replaced")
	ErrPictureRooms    = errors.New("a tile picture names at most 50 distinct rooms")
	ErrNoLifetime      = errors.New("a tile picture has no lifetime")
	ErrPictureTooLarge = errors.New("a tile picture is larger than " + strconv.Itoa(MaxPictureBytes>>20) + " MiB")
	ErrPictureQuota    = errors.New("account picture quota exceeded")
	ErrRooms           = errors.New("an object names one to 50 distinct rooms")
	ErrTTL             = errors.New("lifetime must be positive and at most 7 days")
	ErrTTLTooLong      = errors.New("lifetime must end within 7 days of creation")
	ErrEmpty           = errors.New("an object has at least one byte")
	ErrTooLarge        = errors.New("object is larger than " + strconv.Itoa(MaxObjectBytes>>20) + " MiB")
	ErrQuota           = errors.New("account storage quota exceeded")
	ErrServerQuota     = errors.New("server media limit reached")
	ErrUploadLimit     = errors.New("an account has too many unfinished uploads")
	ErrUploadRate      = errors.New("an account creates uploads too fast")
	ErrNotOwner        = errors.New("only the owner changes an object")
	ErrGate            = errors.New("a closed or answering upload names one room, a member to open for, and a live object that waits for the caller")
)

type Kind int32

const (
	KindPhoto Kind = iota + 1
	KindClip
	KindPicture
)

func ParseKind(s string) (Kind, error) {
	switch s {
	case "photo":
		return KindPhoto, nil
	case "clip":
		return KindClip, nil
	case "picture":
		return KindPicture, nil
	}
	return 0, ErrKind
}

// Declaration is what an upload promises when it is created.
type Declaration struct {
	Kind  Kind
	Rooms [][]byte
	TTL   time.Duration
	Size  int64
	Gate  Gate
}

// Gate keeps an object closed to everybody but its owner until the account OpensFor finishes an upload that Answers it.
type Gate struct {
	OpensFor []byte
	Answers  []byte
	// AnswersOwner is checked at creation and not stored.
	AnswersOwner []byte
}

func (g Gate) check(rooms [][]byte) error {
	used := g.OpensFor != nil || g.Answers != nil || g.AnswersOwner != nil
	if used && len(rooms) != 1 || (g.Answers == nil) != (g.AnswersOwner == nil) {
		return ErrGate
	}
	return nil
}

func (d Declaration) Checked() (Declaration, error) {
	checked, err := NewDeclaration(d.Kind, d.Rooms, d.TTL, d.Size)
	if err != nil {
		return Declaration{}, err
	}
	if d.Kind == KindPicture && (d.Gate.OpensFor != nil || d.Gate.Answers != nil || d.Gate.AnswersOwner != nil) {
		return Declaration{}, ErrGate
	}
	if err := d.Gate.check(checked.Rooms); err != nil {
		return Declaration{}, err
	}
	checked.Gate = d.Gate
	return checked, nil
}

func NewDeclaration(kind Kind, rooms [][]byte, ttl time.Duration, size int64) (Declaration, error) {
	switch kind {
	case KindPhoto, KindClip:
		return newExpiring(kind, rooms, ttl, size)
	case KindPicture:
		return newPicture(rooms, ttl, size)
	}
	return Declaration{}, ErrKind
}

func newExpiring(kind Kind, rooms [][]byte, ttl time.Duration, size int64) (Declaration, error) {
	rooms = distinct(rooms)
	if len(rooms) == 0 || !validRooms(rooms) {
		return Declaration{}, ErrRooms
	}
	if err := CheckTTL(ttl); err != nil {
		return Declaration{}, err
	}
	if size <= 0 {
		return Declaration{}, ErrEmpty
	}
	if size > MaxObjectBytes {
		return Declaration{}, ErrTooLarge
	}
	return Declaration{Kind: kind, Rooms: rooms, TTL: ttl, Size: size}, nil
}

func newPicture(rooms [][]byte, ttl time.Duration, size int64) (Declaration, error) {
	rooms, err := PictureRooms(rooms)
	if err != nil {
		return Declaration{}, err
	}
	if ttl != 0 {
		return Declaration{}, ErrNoLifetime
	}
	if size <= 0 {
		return Declaration{}, ErrEmpty
	}
	if size > MaxPictureBytes {
		return Declaration{}, ErrPictureTooLarge
	}
	return Declaration{Kind: KindPicture, Rooms: rooms, Size: size}, nil
}

// PictureRooms may be empty: then only the owner reads the picture.
func PictureRooms(rooms [][]byte) ([][]byte, error) {
	rooms = distinct(rooms)
	if !validRooms(rooms) {
		return nil, ErrPictureRooms
	}
	return rooms, nil
}

func validRooms(rooms [][]byte) bool {
	return len(rooms) <= MaxRooms && !slices.ContainsFunc(rooms, func(r []byte) bool { return len(r) == 0 })
}

func (d Declaration) ExpiresAt(now time.Time) time.Time {
	if d.Kind == KindPicture {
		return NoEnd
	}
	return now.Add(d.TTL)
}

func CheckTTL(ttl time.Duration) error {
	if ttl <= 0 || ttl > MaxTTL {
		return ErrTTL
	}
	return nil
}

// CheckOpenUploads refuses a new upload to an account that already has limit unfinished ones.
func CheckOpenUploads(open int64, limit int) error {
	if open >= int64(limit) {
		return ErrUploadLimit
	}
	return nil
}

// CheckServerShare refuses an upload that would take an account past its share of the cap of the server; held is
// as in CheckQuota.
func CheckServerShare(held, size, share int64) error {
	if held+Charge(size) > share {
		return ErrServerQuota
	}
	return nil
}

// Usage is the charge of an account's stored objects plus that of the declared size of its unfinished uploads,
// Closed that of the reservations not yet released.
type Usage struct {
	Expiring int64
	Pictures int64
	Closed   int64
}

func (u Usage) Held() int64 {
	return u.Expiring + u.Pictures + u.Closed
}

// CheckQuota refuses an upload that would take an account over the quota of its kind.
func (u Usage) CheckQuota(d Declaration, quota int64) error {
	if d.Kind == KindPicture {
		if u.Pictures+Charge(d.Size) > PictureQuota {
			return ErrPictureQuota
		}
		return nil
	}
	if u.Expiring+Charge(d.Size) > quota {
		return ErrQuota
	}
	return nil
}

func distinct(rooms [][]byte) [][]byte {
	out := make([][]byte, 0, len(rooms))
	for _, r := range rooms {
		if !slices.ContainsFunc(out, func(o []byte) bool { return bytes.Equal(o, r) }) {
			out = append(out, r)
		}
	}
	return out
}

type Object struct {
	ID        []byte
	Owner     []byte
	Device    []byte
	Kind      Kind
	Size      int64
	Rooms     [][]byte
	CreatedAt time.Time
	ExpiresAt time.Time
	OpensFor  []byte
	OpenedAt  time.Time
}

func (o Object) Live(now time.Time) bool {
	return now.Before(o.ExpiresAt)
}

func (o Object) ClosedTo(account []byte) bool {
	return len(o.OpensFor) > 0 && o.OpenedAt.IsZero() && !o.OwnedBy(account)
}

// CheckAnswer accepts an object that is already open: a client whose finished upload was forgotten answers again.
func (o Object) CheckAnswer(answerer, owner, room []byte, now time.Time) error {
	inRoom := slices.ContainsFunc(o.Rooms, func(r []byte) bool { return bytes.Equal(r, room) })
	if !o.Live(now) || !inRoom || !o.OwnedBy(owner) || len(o.OpensFor) == 0 || !bytes.Equal(o.OpensFor, answerer) {
		return ErrGate
	}
	return nil
}

func (o Object) OwnedBy(account []byte) bool {
	return bytes.Equal(o.Owner, account)
}

// WithTTL counts the lifetime from now; it may not end later than MaxTTL after creation, when the bucket
// lifecycle removes the bytes.
func (o Object) WithTTL(now time.Time, ttl time.Duration) (Object, error) {
	if o.Kind == KindPicture {
		return o, ErrNoLifetime
	}
	if err := CheckTTL(ttl); err != nil {
		return o, err
	}
	expires := now.Add(ttl)
	if expires.After(o.CreatedAt.Add(MaxTTL)) {
		return o, ErrTTLTooLong
	}
	o.ExpiresAt = expires
	return o, nil
}

func (o Object) WithoutRoom(room []byte) Object {
	o.Rooms = slices.DeleteFunc(slices.Clone(o.Rooms), func(r []byte) bool { return bytes.Equal(r, room) })
	return o
}

// Orphaned is an object no room can reach.
func (o Object) Orphaned() bool {
	return len(o.Rooms) == 0
}
