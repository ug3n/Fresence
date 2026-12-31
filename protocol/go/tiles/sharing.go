package tiles

import (
	"bytes"
	"cmp"
	"maps"
	"slices"
	"time"
	"unicode/utf8"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

type Fact struct {
	Name  string
	Label string
	Unit  string
}

// FactSet is what the facts say from one start on; a nil value has nothing to say. Bytes is its encoded size.
type FactSet struct {
	Values []*FieldValue
	Bytes  int
}

// FactsFit is asked apart from ArtFits: a drawing stands without facts that are over their bounds.
func FactsFit(facts []Fact, sets []FactSet, starts int) bool {
	if len(facts) == 0 {
		return len(sets) == 0
	}
	names := map[string]bool{}
	for _, f := range facts {
		names[f.Name] = true
		if !factText(f.Label) || !factText(f.Unit) {
			return false
		}
	}
	return len(facts) <= protocol.TileFactsMax && len(names) == len(facts) && len(sets) == starts && len(sets[0].Values) > 0 &&
		!slices.ContainsFunc(sets, func(s FactSet) bool { return !s.fits(len(facts)) })
}

func (s FactSet) fits(facts int) bool {
	return (len(s.Values) == 0 || len(s.Values) == facts) && s.Bytes <= protocol.TileFactsMaxBytes &&
		!slices.ContainsFunc(s.Values, func(v *FieldValue) bool {
			return v != nil && (v.Key != nil || v.Text != nil && !factText(*v.Text) || v.Choice != nil && !factText(*v.Choice))
		})
}

func PlacedFit(tiles int) bool { return tiles <= protocol.TilesPlacedMax }

func factText(text string) bool { return utf8.RuneCountInString(text) <= protocol.TileFactTextMaxChars }

// FactsAt is what the facts say at a moment of the drawing.
func FactsAt(sets []FactSet, moment int) []*FieldValue {
	for i := min(moment, len(sets)-1); i >= 0; i-- {
		if len(sets[i].Values) > 0 {
			return sets[i].Values
		}
	}
	return nil
}

// FactTimes takes TileFact.at by name, nil for a fact from no input, and TileRenewal.facts_at.
func FactTimes(drawn map[string]*time.Time, renewed map[string]time.Time) map[string]*time.Time {
	times := maps.Clone(drawn)
	for name := range drawn {
		if at, ok := renewed[name]; ok {
			times[name] = &at
		}
	}
	return times
}

// Open is an entry of AccountContent.open_tiles; Tile is that of a ProgramTile. A widget of the card has no rooms.
type Open struct {
	ID       string    `json:"id"`
	Tile     string    `json:"tile"`
	Rooms    [][]byte  `json:"rooms"`
	OpenedAt time.Time `json:"opened_at"`
}

// OffCard is the ids of Layout.off_card for a room whose card shows `card`.
func OffCard(open []Open, room []byte, card []Open) []string {
	left := slices.DeleteFunc(slices.Clone(open), func(o Open) bool {
		onCard := slices.ContainsFunc(card, func(w Open) bool { return w.ID == o.ID || o.Tile != "" && w.Tile == o.Tile })
		return onCard || !slices.ContainsFunc(o.Rooms, func(r []byte) bool { return bytes.Equal(r, room) })
	})
	slices.SortFunc(left, func(a, b Open) int { return cmp.Or(a.OpenedAt.Compare(b.OpenedAt), cmp.Compare(a.ID, b.ID)) })
	ids := []string{}
	for _, o := range left[:min(len(left), protocol.OffCardTilesMax)] {
		ids = append(ids, o.ID)
	}
	return ids
}

type Ref struct {
	Element string `json:"element"`
	Device  []byte `json:"device"`
}

// Placed is a PlacedTile, or what one of a tile on show would be.
type Placed struct {
	Tile   string `json:"tile"`
	Kind   uint32 `json:"kind"`
	From   []Ref  `json:"from"`
	Widget string `json:"widget"`
}

const (
	photosKind = 18
	seasonKind = 24
)

// PlacedAmong is the index of the tile a placed one means in row, detail and off_card, or -1.
func PlacedAmong(placed Placed, shown []Placed) int {
	best, most := -1, 0
	for i, s := range shown {
		if likeness := placed.likeness(s); likeness > most {
			best, most = i, likeness
		}
	}
	return best
}

func (p Placed) likeness(shown Placed) int {
	if p.Tile != "" || shown.Tile != "" {
		if p.Tile == shown.Tile {
			return 1
		}
		return 0
	}
	if p.Kind == 0 || p.Kind != shown.Kind {
		return 0
	}
	same := p.Widget != "" && p.Widget == shown.Widget
	shared := p.shared(shown)
	bare := len(p.From) == 0 && len(shown.From) == 0
	known := shared > 0 || bare && (same || p.Kind == photosKind || p.Kind == seasonKind)
	switch {
	case !known:
		return 0
	case same:
		return len(p.From) + 2
	}
	return shared + 1
}

func (p Placed) shared(shown Placed) int {
	shared := 0
	for _, ref := range p.From {
		if slices.ContainsFunc(shown.From, ref.reads) {
			shared++
		}
	}
	return shared
}

func (r Ref) reads(other Ref) bool {
	return r.Element == other.Element && (len(r.Device) == 0 || len(other.Device) == 0 || bytes.Equal(r.Device, other.Device))
}
