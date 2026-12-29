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

var (
	ErrKind        = errors.New("kind must be photo or clip")
	ErrRooms       = errors.New("an object names one to 50 distinct rooms")
	ErrTTL         = errors.New("lifetime must be positive and at most 7 days")
	ErrTTLTooLong  = errors.New("lifetime must end within 7 days of creation")
	ErrEmpty       = errors.New("an object has at least one byte")
	ErrTooLarge    = errors.New("object is larger than " + strconv.Itoa(MaxObjectBytes>>20) + " MiB")
	ErrQuota       = errors.New("account storage quota exceeded")
	ErrServerQuota = errors.New("server media limit reached")
	ErrUploadLimit = errors.New("an account has too many unfinished uploads")
	ErrUploadRate  = errors.New("an account creates uploads too fast")
	ErrNotOwner    = errors.New("only the owner changes an object")
	ErrGate        = errors.New("a closed or answering upload names one room, a member to open for, and a live object that waits for the caller")
)

type Kind int32

const (
	KindPhoto Kind = iota + 1
	KindClip
)

func ParseKind(s string) (Kind, error) {
	switch s {
	case "photo":
		return KindPhoto, nil
	case "clip":
		return KindClip, nil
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
	if err := d.Gate.check(checked.Rooms); err != nil {
		return Declaration{}, err
	}
	checked.Gate = d.Gate
	return checked, nil
}

func NewDeclaration(kind Kind, rooms [][]byte, ttl time.Duration, size int64) (Declaration, error) {
	if kind != KindPhoto && kind != KindClip {
		return Declaration{}, ErrKind
	}
	rooms = distinct(rooms)
	if len(rooms) == 0 || len(rooms) > MaxRooms || slices.ContainsFunc(rooms, func(r []byte) bool { return len(r) == 0 }) {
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

// CheckQuota refuses an upload that would take an account over its quota; held is the charge of stored objects
// plus that of the declared size of unfinished uploads.
func CheckQuota(held, size, quota int64) error {
	if held+Charge(size) > quota {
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
