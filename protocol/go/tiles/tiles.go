// Package tiles holds the rules of content/v1/tile.proto that all devices have to reckon alike. The server cannot read these
// messages, so there are no generated types: the structs carry the fields the rules look at, by their proto JSON names.
package tiles

import (
	"bytes"
	"cmp"
	"crypto/sha256"
	"encoding/binary"
	"maps"
	"math"
	"slices"
	"time"
	"unicode/utf8"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

// Drawing is the version of a TileDrawing or of the TileRenewal that names it.
type Drawing struct {
	Seq        int64       `json:"seq"`
	Upto       uint64      `json:"upto"`
	Rev        uint64      `json:"rev"`
	Starts     []time.Time `json:"starts"`
	ValidUntil time.Time   `json:"valid_until"`

	FactsAt map[string]time.Time `json:"facts_at"` // of a renewal only
}

type Withdrawal struct {
	Seq         int64      `json:"seq"`
	Until       *time.Time `json:"until"`
	StandingSeq int64      `json:"standing_seq"`
}

func (w Withdrawal) covers(seq int64, now time.Time) bool {
	if w.Until == nil || w.Until.After(now) {
		return seq <= w.Seq
	}
	return seq <= w.StandingSeq
}

// Held is what one device of the owner has in the room about a tile.
type Held struct {
	Device     []byte      `json:"device"`
	Drawing    *Drawing    `json:"drawing"`
	Renewal    *Drawing    `json:"renewal"`
	Withdrawal *Withdrawal `json:"withdrawal"`
}

type ShownDrawing struct {
	Device []byte
	Drawing
}

// Shown is the drawing every viewer picks, with its renewal applied, or nil.
func Shown(held []Held, now time.Time) *ShownDrawing {
	var best *ShownDrawing
	for _, h := range held {
		if h.Drawing == nil {
			continue
		}
		shown := &ShownDrawing{Device: h.Device, Drawing: renewed(*h.Drawing, h.Renewal)}
		if !withdrawn(shown.Seq, held, now) && (best == nil || compareShown(shown, best) > 0) {
			best = shown
		}
	}
	return best
}

func renewed(drawing Drawing, renewal *Drawing) Drawing {
	if renewal == nil || renewal.Rev != drawing.Rev || len(renewal.Starts) != len(drawing.Starts) || compareVersion(*renewal, drawing) < 0 {
		return drawing
	}
	return *renewal
}

func withdrawn(seq int64, held []Held, now time.Time) bool {
	return slices.ContainsFunc(held, func(h Held) bool {
		return h.Withdrawal != nil && h.Withdrawal.covers(seq, now)
	})
}

func compareVersion(a, b Drawing) int {
	return cmp.Or(cmp.Compare(a.Seq, b.Seq), cmp.Compare(a.Upto, b.Upto))
}

func compareShown(a, b *ShownDrawing) int {
	return cmp.Or(compareVersion(a.Drawing, b.Drawing), a.ValidUntil.Compare(b.ValidUntil), bytes.Compare(b.Device, a.Device))
}

type Moment struct {
	Moment int  `json:"moment"`
	Old    bool `json:"old"`
}

// MomentAt is what of the drawing on show a viewer draws at server time `now`.
func MomentAt(drawing Drawing, now time.Time) Moment {
	passed := 0
	for i, start := range drawing.Starts {
		if !start.After(now) {
			passed = i
		}
	}
	return Moment{Moment: passed, Old: !now.Before(drawing.ValidUntil)}
}

// Snapshot is what orders the TileSnapshot writes of a tile in one room.
type Snapshot struct {
	Round uint32 `json:"round"`
	Upto  uint64 `json:"upto"`
	Seq   int64  `json:"seq"`
}

// LatestSnapshot is the index of the one that holds among writes in the order of the log, -1 for none.
func LatestSnapshot(log []Snapshot) int {
	best := -1
	for i, s := range log {
		if best < 0 || cmp.Or(cmp.Compare(s.Round, log[best].Round), cmp.Compare(s.Upto, log[best].Upto), cmp.Compare(s.Seq, log[best].Seq)) >= 0 {
			best = i
		}
	}
	return best
}

type InputValue struct {
	Data any       `json:"data"`
	At   time.Time `json:"at"`
}

type InputFailure struct {
	At      time.Time `json:"at"`
	Status  uint32    `json:"status"`
	Problem string    `json:"problem"`
	Since   time.Time `json:"since"`
}

type Input struct {
	Device  []byte        `json:"device"`
	Asked   uint64        `json:"asked"`
	Value   *InputValue   `json:"value"`
	Failure *InputFailure `json:"failure"`
}

// Reading is an input over all devices. The failure stays beside a later value, Failed says that it is the later one.
type Reading struct {
	Value         *InputValue   `json:"value"`
	ValueDevice   []byte        `json:"value_device"`
	Failure       *InputFailure `json:"failure"`
	FailureDevice []byte        `json:"failure_device"`
	Failed        bool          `json:"failed"`
}

func MergeInputs(inputs []Input, asked uint64) Reading {
	var read Reading
	present := slices.DeleteFunc(slices.Clone(inputs), func(in Input) bool { return in.Asked != asked })
	slices.SortStableFunc(present, func(a, b Input) int { return bytes.Compare(a.Device, b.Device) })
	for _, in := range present {
		if in.Value != nil && (read.Value == nil || in.Value.At.After(read.Value.At)) {
			read.Value, read.ValueDevice = in.Value, in.Device
		}
		if in.Failure != nil && (read.Failure == nil || in.Failure.At.After(read.Failure.At)) {
			read.Failure, read.FailureDevice = in.Failure, in.Device
		}
	}
	if read.Failure == nil || !read.afterValue(read.Failure.At) {
		return read
	}
	failure := *read.Failure
	failure.Since = read.downSince(present)
	read.Failure, read.Failed = &failure, true
	return read
}

func (r Reading) afterValue(at time.Time) bool { return r.Value == nil || at.After(r.Value.At) }

func (r Reading) downSince(inputs []Input) time.Time {
	since := r.Failure.At
	for _, in := range inputs {
		if in.Failure == nil || !r.afterValue(in.Failure.At) {
			continue
		}
		for _, at := range []time.Time{in.Failure.At, in.Failure.Since} {
			if !at.IsZero() && r.afterValue(at) && at.Before(since) {
				since = at
			}
		}
	}
	return since
}

type Date struct {
	Year  uint32 `json:"year"`
	Month uint32 `json:"month"`
	Day   uint32 `json:"day"`
}

type Place struct {
	Name  string `json:"name"`
	Area  string `json:"area"`
	LatE4 int32  `json:"lat_e4"`
	LonE4 int32  `json:"lon_e4"`
}

type Picture struct {
	MediaID []byte `json:"media_id"`
}

type FieldValue struct {
	Number  *float64 `json:"number"`
	Text    *string  `json:"text"`
	Choice  *string  `json:"choice"`
	On      *bool    `json:"on"`
	Date    *Date    `json:"date"`
	Time    *uint32  `json:"time"`
	Place   *Place   `json:"place"`
	Picture *Picture `json:"picture"`
	Key     *string  `json:"key"`
}

// Asked is TileInput.asked. `settings` are the values the input's functions get, defaults of the program included;
// `computer` is the one the line belongs to, nil for an address and a line any computer may run.
func Asked(part, line string, settings map[string]FieldValue, computer []byte) uint64 {
	b := sized(sized(nil, part), line)
	for _, name := range slices.Sorted(maps.Keys(settings)) {
		kind, value := settings[name].bytes()
		b = sized(append(sized(b, name), kind), value)
	}
	if computer != nil {
		b = sized(b, computer)
	}
	sum := sha256.Sum256(b)
	return binary.BigEndian.Uint64(sum[:])
}

func (v FieldValue) bytes() (kind byte, value []byte) {
	switch {
	case v.Number != nil:
		return 1, binary.BigEndian.AppendUint64(nil, math.Float64bits(*v.Number+0))
	case v.Text != nil:
		return 2, []byte(*v.Text)
	case v.Choice != nil:
		return 3, []byte(*v.Choice)
	case v.On != nil:
		if *v.On {
			return 4, []byte{1}
		}
		return 4, []byte{0}
	case v.Date != nil:
		return 5, words(v.Date.Year, v.Date.Month, v.Date.Day)
	case v.Time != nil:
		return 6, words(*v.Time)
	case v.Place != nil:
		return 7, append(sized(sized(nil, v.Place.Name), v.Place.Area), words(uint32(v.Place.LatE4), uint32(v.Place.LonE4))...) //nolint:gosec // two's complement on purpose
	case v.Picture != nil:
		return 8, v.Picture.MediaID
	case v.Key != nil:
		return 9, []byte(*v.Key)
	}
	return 0, nil
}

func words(values ...uint32) []byte {
	var b []byte
	for _, v := range values {
		b = binary.BigEndian.AppendUint32(b, v)
	}
	return b
}

func sized[T string | []byte](b []byte, part T) []byte {
	return append(binary.BigEndian.AppendUint32(b, uint32(len(part))), part...) //nolint:gosec // far below 4 GiB
}

type Record struct {
	ID       []byte                `json:"id"`
	At       time.Time             `json:"at"`
	By       []byte                `json:"by"`
	Fields   map[string]FieldValue `json:"fields"`
	EditedAt time.Time             `json:"edited_at"`
	Deleted  bool                  `json:"deleted"`
	Room     []byte                `json:"room"`
}

// RoomRecords is what a room and `share` for it get of the joined records of a tile. A friend's act that names no room
// goes to none.
func RoomRecords(records []Record, room []byte) []Record {
	return slices.DeleteFunc(slices.Clone(records), func(r Record) bool {
		everywhere := len(r.Room) == 0 && len(r.By) == 0
		return r.Deleted || !everywhere && (len(r.Room) == 0 || !bytes.Equal(r.Room, room))
	})
}

type Records struct {
	Device  []byte   `json:"device"`
	Records []Record `json:"records"`
}

// MergeRecords joins the objects of one tile by `at`, then id. Deleted records stay in the result.
func MergeRecords(objects []Records) []Record {
	sorted := slices.SortedStableFunc(slices.Values(objects), func(a, b Records) int { return bytes.Compare(a.Device, b.Device) })
	newest := map[string]Record{}
	for _, object := range sorted {
		for _, record := range object.Records {
			held, ok := newest[string(record.ID)]
			if !ok || record.EditedAt.After(held.EditedAt) {
				newest[string(record.ID)] = record
			}
		}
	}
	return slices.SortedFunc(maps.Values(newest), func(a, b Record) int {
		return cmp.Or(a.At.Compare(b.At), bytes.Compare(a.ID, b.ID))
	})
}

// EditedAt is the time a new version of a record gets; `replaced` is zero for a record a fold made.
func EditedAt(now, replaced time.Time) time.Time {
	if next := replaced.Add(time.Millisecond); !replaced.IsZero() && next.After(now) {
		return next
	}
	return now
}

// FoldedID is the id of the record a friend's touch becomes.
func FoldedID(room, device []byte, round uint32, n uint64) []byte {
	b := binary.BigEndian.AppendUint32(sized(sized(nil, room), device), round)
	sum := sha256.Sum256(binary.BigEndian.AppendUint64(b, n))
	return sum[:16]
}

// FriendMayAdd counts deleted records too, over the UTC day of the touch, so that all devices of the owner count alike.
func FriendMayAdd(records []Record, by []byte, at time.Time) bool {
	day := at.UTC().Truncate(24 * time.Hour)
	made := 0
	for _, r := range records {
		if bytes.Equal(r.By, by) && r.At.UTC().Truncate(24*time.Hour).Equal(day) {
			made++
		}
	}
	return made < protocol.TileFriendRecordsPerDay
}

func DrawingFits(packed int, starts []time.Time) bool {
	rising := true
	for i := 1; i < len(starts); i++ {
		rising = rising && starts[i].After(starts[i-1])
	}
	return packed <= protocol.TileArtMaxPackedBytes && len(starts) > 0 && len(starts) <= protocol.TileMomentsMax && rising
}

// ArtFits takes the size of the unpacked TileArt and the count of `later` of each size.
func ArtFits(unpacked int, later []int, starts, glyphs, pictures int) bool {
	return unpacked <= protocol.TileArtMaxUnpackedBytes &&
		!slices.ContainsFunc(later, func(n int) bool { return n != starts-1 }) &&
		glyphs <= protocol.TileArtGlyphSetsMax && pictures <= protocol.TileArtPicturesMax
}

// ProgramFits takes the sizes of tile.js packed and unpacked; a TileView has no source.
func ProgramFits(packed, unpacked int, source string) bool {
	return packed <= protocol.TileCodeMaxPackedBytes && unpacked <= protocol.TileCodeMaxUnpackedBytes &&
		len(source) <= protocol.TileSourceMaxBytes
}

func KnobsFit(knobs int) bool { return knobs <= protocol.TileKnobsMax }

func SharedFits(encoded int) bool { return encoded <= protocol.TileSharedMaxBytes }

func InputFits(encoded int) bool { return encoded <= protocol.TileInputMaxBytes }

func AskedFits(encoded int) bool { return encoded <= protocol.TileAskedMaxBytes }

func RecordFits(fields map[string]FieldValue) bool {
	for _, v := range fields {
		if v.Text != nil && utf8.RuneCountInString(*v.Text) > protocol.TileRecordTextMaxChars {
			return false
		}
	}
	return len(fields) <= protocol.TileRecordFieldsMax
}

type RecordsBound string

const (
	WithinBounds  RecordsBound = ""
	AccountBound  RecordsBound = "account"
	TileBound     RecordsBound = "tile"
	NextPartBound RecordsBound = "object"
)

// BoundOfRecords names the bound a write would pass, by the sizes after it; at NextPartBound the record goes to the next part.
func BoundOfRecords(object, tile, account, objects int) RecordsBound {
	switch {
	case account > protocol.AccountRecordsMaxBytes || objects > protocol.AccountRecordsMaxObjects:
		return AccountBound
	case tile > protocol.TileRecordsMaxBytes:
		return TileBound
	case object > protocol.TileRecordsObjectMaxBytes:
		return NextPartBound
	}
	return WithinBounds
}
