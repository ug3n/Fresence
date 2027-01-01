package tiles_test

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/ug3n/Fresence/protocol/go/tiles"
)

func table[C any](t *testing.T, path string) []C {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "tests", "cases", path))
	if err != nil {
		t.Fatal(err)
	}
	var cases []C
	if err := json.Unmarshal(raw, &cases); err != nil {
		t.Fatalf("%s: %v", path, err)
	}
	if len(cases) == 0 {
		t.Fatalf("%s: no cases", path)
	}
	return cases
}

func same(t *testing.T, name string, got, want any) {
	t.Helper()
	if !reflect.DeepEqual(got, want) {
		t.Errorf("%s:\n got %+v\nwant %+v", name, got, want)
	}
}

func TestShownDrawing(t *testing.T) {
	t.Parallel()
	for _, file := range []string{"order", "renewal", "withdrawal"} {
		for _, c := range table[struct {
			Name string
			Now  time.Time
			Held []tiles.Held
			Want *struct {
				Device  []byte
				Drawing tiles.Drawing
				FactsAt map[string]time.Time `json:"facts_at"`
			}
		}](t, "tile-drawings/"+file+".json") {
			var want *tiles.ShownDrawing
			if c.Want != nil {
				want = &tiles.ShownDrawing{Device: c.Want.Device, Drawing: c.Want.Drawing}
				want.FactsAt = c.Want.FactsAt
			}
			same(t, c.Name, tiles.Shown(c.Held, c.Now), want)
		}
	}
}

func TestMomentAt(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name    string
		Now     time.Time
		Drawing tiles.Drawing
		Want    tiles.Moment
	}](t, "tile-drawings/moment.json") {
		same(t, c.Name, tiles.MomentAt(c.Drawing, c.Now), c.Want)
	}
}

func TestLatestSnapshot(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name string
		Log  []tiles.Snapshot
		Want int
	}](t, "tile-snapshots/order.json") {
		same(t, c.Name, tiles.LatestSnapshot(c.Log), c.Want)
	}
}

func TestRoomRecords(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name    string
		Room    []byte
		Records []tiles.Record
		Want    [][]byte
	}](t, "tile-records/room.json") {
		got := [][]byte{}
		for _, record := range tiles.RoomRecords(c.Records, c.Room) {
			got = append(got, record.ID)
		}
		same(t, c.Name, got, c.Want)
	}
}

func TestMergeInputs(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name   string
		Asked  uint64
		Inputs []tiles.Input
		Want   tiles.Reading
	}](t, "tile-inputs/merge.json") {
		same(t, c.Name, tiles.MergeInputs(c.Inputs, c.Asked), c.Want)
	}
}

func TestAsked(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name, Part, Line, Want string
		Settings               map[string]tiles.FieldValue
		Computer               []byte
	}](t, "tile-inputs/asked.json") {
		same(t, c.Name, fmt.Sprintf("%016x", tiles.Asked(c.Part, c.Line, c.Settings, c.Computer)), c.Want)
	}
}

func TestRecords(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name    string
		Objects []tiles.Records
		Want    []tiles.Record
	}](t, "tile-records/merge.json") {
		if got := tiles.MergeRecords(c.Objects); len(got)+len(c.Want) > 0 {
			same(t, c.Name, got, c.Want)
		}
	}
	for _, c := range table[struct {
		Name                string
		Now, Replaced, Want time.Time
	}](t, "tile-records/edited.json") {
		same(t, c.Name, tiles.EditedAt(c.Now, c.Replaced), c.Want)
	}
	for _, c := range table[struct {
		Name               string
		Room, Device, Want []byte
		Round              uint32
		N                  uint64 `json:",string"`
	}](t, "tile-records/folded.json") {
		same(t, c.Name, tiles.FoldedID(c.Room, c.Device, c.Round, c.N), c.Want)
	}
}

type body struct {
	Name, Of, Text                                 string
	Bytes, Starts, Glyphs, Pictures, Fields, Times int
	Unpacked, Knobs, Facts, Tiles                  int
	In                                             string
	Step                                           *int
	Later, Sets                                    []int
	Want                                           bool
}

func fits(t *testing.T, c body) bool {
	t.Helper()
	switch c.Of {
	case "drawing":
		step := 1
		if c.Step != nil {
			step = *c.Step
		}
		starts := make([]time.Time, c.Starts)
		for i := range starts {
			starts[i] = time.Unix(int64(1_800_000_000+i*step), 0)
		}
		return tiles.DrawingFits(c.Bytes, starts)
	case "art":
		return tiles.ArtFits(0, c.Later, c.Starts, c.Glyphs, c.Pictures)
	case "unpacked-art":
		return tiles.ArtFits(c.Bytes, nil, 1, 0, 0)
	case "program":
		return tiles.ProgramFits(c.Bytes, c.Unpacked, strings.Repeat(c.Text, c.Times))
	case "view":
		return tiles.ProgramFits(c.Bytes, 0, "") && tiles.KnobsFit(c.Knobs)
	case "knobs":
		return tiles.KnobsFit(c.Knobs)
	case "shared":
		return tiles.SharedFits(c.Bytes)
	case "input":
		return tiles.InputFits(c.Bytes)
	case "asked":
		return tiles.AskedFits(c.Bytes)
	case "record":
		return tiles.RecordFits(texts(c.Fields, strings.Repeat(c.Text, c.Times)))
	default:
		return sharingFits(t, c)
	}
}

func texts(count int, text string) map[string]tiles.FieldValue {
	fields := map[string]tiles.FieldValue{}
	for i := range count {
		fields[strconv.Itoa(i)] = tiles.FieldValue{Text: &text}
	}
	return fields
}

func TestBounds(t *testing.T) {
	t.Parallel()
	for _, file := range []string{"fits", "sharing"} {
		for _, c := range table[body](t, "tile-bounds/"+file+".json") {
			same(t, c.Name, fits(t, c), c.Want)
		}
	}
	for _, c := range table[struct {
		Name                           string
		Object, Tile, Account, Objects int
		Want                           tiles.RecordsBound
	}](t, "tile-bounds/records.json") {
		same(t, c.Name, tiles.BoundOfRecords(c.Object, c.Tile, c.Account, c.Objects), c.Want)
	}
	for _, c := range table[struct {
		Name string
		At   time.Time
		By   []byte
		Made []struct {
			tiles.Record

			Count int
		}
		Want bool
	}](t, "tile-bounds/friend.json") {
		var records []tiles.Record
		for _, made := range c.Made {
			for i := range made.Count {
				made.ID = bytes.Repeat([]byte{byte(i)}, 16)
				records = append(records, made.Record)
			}
		}
		same(t, c.Name, tiles.FriendMayAdd(records, c.By, c.At), c.Want)
	}
}
