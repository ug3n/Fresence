package tiles_test

import (
	"fmt"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/ug3n/Fresence/protocol/go/tiles"
)

func sharingFits(t *testing.T, c body) bool {
	t.Helper()
	switch c.Of {
	case "facts":
		return factsFit(c)
	case "fact-set":
		return tiles.FactsFit([]tiles.Fact{{Name: "a"}}, []tiles.FactSet{{Values: make([]*tiles.FieldValue, 1), Bytes: c.Bytes}}, 1)
	case "placed":
		return tiles.PlacedFit(c.Tiles)
	default:
		t.Fatalf("%s: unknown body %q", c.Name, c.Of)
	}
	return false
}

func factsFit(c body) bool {
	text := strings.Repeat(c.Text, c.Times)
	facts := make([]tiles.Fact, c.Facts)
	for i := range facts {
		facts[i].Name = strconv.Itoa(i)
		switch c.In {
		case "name":
			facts[i].Name = text
		case "label":
			facts[i].Label = text
		case "unit":
			facts[i].Unit = text
		}
	}
	value := map[string]tiles.FieldValue{"text": {Text: &text}, "choice": {Choice: &text}, "key": {Key: &text}}[c.In]
	sets := make([]tiles.FactSet, len(c.Sets))
	for i, count := range c.Sets {
		for range count {
			sets[i].Values = append(sets[i].Values, &value)
		}
	}
	return tiles.FactsFit(facts, sets, c.Starts)
}

func TestFactsAt(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name   string
		Sets   [][]*tiles.FieldValue
		Moment int
		Want   []*tiles.FieldValue
	}](t, "tile-facts/shown.json") {
		sets := make([]tiles.FactSet, len(c.Sets))
		for i, values := range c.Sets {
			sets[i].Values = values
		}
		if got := tiles.FactsAt(sets, c.Moment); len(got)+len(c.Want) > 0 {
			same(t, c.Name, got, c.Want)
		}
	}
}

func TestFactTimes(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name     string
		At, Want map[string]*time.Time
		Renewed  map[string]time.Time
	}](t, "tile-facts/ages.json") {
		same(t, c.Name, tiles.FactTimes(c.At, c.Renewed), c.Want)
	}
}

func TestOffCard(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name string
		Room []byte
		Open []struct {
			tiles.Open

			Count int
		}
		Card []tiles.Open
		Want []string
	}](t, "tile-sharing/off-card.json") {
		var open []tiles.Open
		for _, one := range c.Open {
			if one.Count == 0 {
				open = append(open, one.Open)
			}
			for i := range one.Count {
				made := one.Open
				made.ID = fmt.Sprintf("%s%02d", one.ID, i)
				open = append(open, made)
			}
		}
		same(t, c.Name, tiles.OffCard(open, c.Room, c.Card), c.Want)
	}
}

func TestPlacedAmong(t *testing.T) {
	t.Parallel()
	for _, c := range table[struct {
		Name   string
		Placed tiles.Placed
		Shown  []tiles.Placed
		Want   int
	}](t, "tile-sharing/placed.json") {
		same(t, c.Name, tiles.PlacedAmong(c.Placed, c.Shown), c.Want)
	}
}
