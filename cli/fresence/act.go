//go:build linux

package main

import (
	"cmp"
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"slices"
	"strconv"
	"strings"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

type ownTile struct {
	roomID, roomName string
	id, name         string
	taps             []tileTap
}

type tileTap struct{ act, value string }

func (t tileTap) shell() string {
	if t.value == "" {
		return shellWord(t.act)
	}
	return shellWord(t.act) + " " + shellWord(t.value)
}

func parseAct(args []string) (command, error) {
	if len(args) > 4 {
		return nil, errors.New("act takes a room, a tile, an act and at most one value")
	}
	return func(runtimeDir string, out output) error {
		if len(args) >= 3 {
			err := tap(runtimeDir, out, actOf(args[0], args[1], args[2:]), args[1])
			var refused *refusedError
			if !errors.As(err, &refused) || refused.reply.Code != protocol.ApiErrorCodeUnknownTile {
				return err
			}
		}
		tiles, err := ownTiles(runtimeDir)
		if err != nil {
			return err
		}
		act, listed, err := resolveAct(tiles, args)
		if err != nil {
			return err
		}
		if act != nil {
			return tap(runtimeDir, out, act, calledByID(tiles, act.Tile))
		}
		return printTaps(out, tiles, listed)
	}, nil
}

func actOf(room, tile string, actAndValue []string) *protocol.ApiAct {
	act := &protocol.ApiAct{Room: room, Tile: tile, Act: actAndValue[0]}
	if len(actAndValue) > 1 {
		act.Value = actValue(actAndValue[1])
	}
	return act
}

// The app tells the number of a tap from its text, so JSON quotes keep a numeric text a text.
func actValue(arg string) protocol.ApiActValue {
	var value any
	if json.Unmarshal([]byte(arg), &value) == nil {
		switch value.(type) {
		case float64, string:
			return value
		}
	}
	return arg
}

func tap(runtimeDir string, out output, act *protocol.ApiAct, called string) error {
	return exchange(runtimeDir, protocol.ApiRequest{Act: act}, func(ok json.RawMessage) error {
		return printActed(out, called, ok)
	})
}

func ownTiles(runtimeDir string) ([]ownTile, error) {
	var result protocol.ApiResult
	request := protocol.ApiRequest{Get: &protocol.ApiRead{Scenes: new(true)}}
	err := exchange(runtimeDir, request, func(ok json.RawMessage) (err error) {
		result, err = decodePrintable(ok)
		return err
	})
	var tiles []ownTile
	for _, room := range result.Rooms {
		for _, person := range room.People {
			if isSet(person.Me) {
				tiles = append(tiles, customTiles(room, person)...)
			}
		}
	}
	return tiles, err
}

func customTiles(room protocol.ApiRoom, person protocol.ApiPerson) []ownTile {
	var tiles []ownTile
	for _, tile := range person.Tiles {
		if tile.Type != "scene" || tile.ID == nil {
			continue
		}
		tiles = append(tiles, ownTile{
			roomID: room.ID, roomName: room.Name, id: *tile.ID, name: customTileName(tile, ""), taps: sceneTaps(tile.Scene),
		})
	}
	return tiles
}

func sceneTaps(scene *protocol.ApiScene) []tileTap {
	if scene == nil {
		return nil
	}
	taps := append(argumentsOf(scene.Tap), nodeTaps(scene.Nodes)...)
	if scene.Back != nil {
		taps = append(taps, nodeTaps(scene.Back.Nodes)...)
	}
	var offered []tileTap
	for _, tap := range taps {
		if !slices.Contains(offered, tap) {
			offered = append(offered, tap)
		}
	}
	return offered
}

func nodeTaps(nodes []protocol.ApiSceneNode) []tileTap {
	var taps []tileTap
	for _, node := range nodes {
		taps = append(taps, argumentsOf(node.Tap)...)
		if node.Clip != nil {
			taps = append(taps, nodeTaps([]protocol.ApiSceneNode{*node.Clip})...)
		}
		if node.Group != nil {
			taps = append(taps, nodeTaps(node.Group.Children)...)
		}
	}
	return taps
}

func argumentsOf(tap *protocol.ApiTap) []tileTap {
	switch {
	case tap == nil:
		return nil
	case tap.Number != nil:
		return []tileTap{{tap.Act, strconv.FormatFloat(*tap.Number, 'f', -1, 64)}}
	case tap.Text != nil:
		return []tileTap{{tap.Act, textArgument(*tap.Text)}}
	}
	return []tileTap{{act: tap.Act}}
}

func textArgument(text string) string {
	if text != "" && actValue(text) == any(text) {
		return text
	}
	return strconv.Quote(text)
}

var plainWord = regexp.MustCompile(`^[\w@%+=:,./-]+$`)

func shellWord(text string) string {
	if plainWord.MatchString(text) {
		return text
	}
	return "'" + strings.ReplaceAll(text, "'", `'\''`) + "'"
}

func resolveAct(tiles []ownTile, args []string) (act *protocol.ApiAct, listed []ownTile, err error) {
	if len(args) == 0 {
		return nil, tiles, nil
	}
	inRoom := matching(tiles, args[0], ownTile.room)
	if len(args) == 1 && len(inRoom) > 0 {
		return nil, inRoom, nil
	}
	if len(args) > 1 {
		if found := matching(inRoom, args[1], ownTile.names); len(found) > 0 {
			return actOn(found, args[1], args[2:])
		}
	}
	if found := matching(tiles, args[0], ownTile.names); len(found) > 0 && len(args) < 4 {
		return actOn(found, args[0], args[1:])
	}
	wanted := args[0]
	if len(args) == 4 || len(args) > 1 && len(inRoom) > 0 {
		wanted += " " + args[1]
	}
	return nil, nil, unknownTile("no custom tile of your own matches %q", wanted)
}

func (t ownTile) room() (id, name string) { return t.roomID, t.roomName }

func (t ownTile) names() (id, name string) { return t.id, t.name }

func (t ownTile) called() string { return cmp.Or(t.name, t.id) }

func calledByID(tiles []ownTile, id string) string {
	return matching(tiles, id, ownTile.names)[0].called()
}

func matching(tiles []ownTile, wanted string, names func(ownTile) (id, name string)) []ownTile {
	var byID, byName []ownTile
	for _, tile := range tiles {
		id, name := names(tile)
		if id == wanted {
			byID = append(byID, tile)
		}
		if strings.EqualFold(name, wanted) {
			byName = append(byName, tile)
		}
	}
	if len(byID) > 0 {
		return byID
	}
	return byName
}

func actOn(found []ownTile, name string, actAndValue []string) (*protocol.ApiAct, []ownTile, error) {
	if len(actAndValue) == 0 {
		return nil, found, nil
	}
	if len(found) == 1 {
		return actOf(found[0].roomID, found[0].id, actAndValue), nil, nil
	}
	places := make([]string, 0, len(found))
	for _, tile := range found {
		places = append(places, fmt.Sprintf("%s %s (%s)", tile.roomID, tile.id, tile.roomName))
	}
	return nil, nil, unknownTile("%q is more than one tile, start with a room and a tile: %s", name, strings.Join(places, ", "))
}

func unknownTile(format string, args ...any) error {
	return &refusedError{reply: protocol.ApiError{Code: protocol.ApiErrorCodeUnknownTile, Message: fmt.Sprintf(format, args...)}}
}

func printTaps(out output, all, listed []ownTile) error {
	listed = slices.DeleteFunc(slices.Clone(listed), func(t ownTile) bool { return len(t.taps) == 0 })
	var lines []string
	if out.term == nil {
		for _, tile := range listed {
			for _, tap := range tile.taps {
				lines = append(lines, fmt.Sprintf("fresence act %s %s %s\n", shellWord(tile.roomID), shellWord(tile.id), tap.shell()))
			}
		}
	} else {
		width, _ := out.term.size()
		for _, line := range tapLines(all, listed, out.term.colors()) {
			lines = append(lines, cut(line, width)+"\n")
		}
	}
	_, err := fmt.Fprint(out, strings.Join(lines, ""))
	return err
}

func tapLines(all, listed []ownTile, colors palette) []string {
	if len(listed) == 0 {
		return []string{colors.quiet().Render("Nothing to tap: only custom tiles of your own card take taps")}
	}
	var lines []string
	for i, tile := range listed {
		if i == 0 || listed[i-1].roomID != tile.roomID {
			if i > 0 {
				lines = append(lines, "")
			}
			lines = append(lines, strong.Foreground(colors.accent).Render(tile.roomName)+colors.quiet().Render("  "+tile.roomID))
		}
		title := strong.Render(tile.id)
		if tile.name != "" && tile.name != tile.id {
			title = strong.Render(tile.name) + colors.quiet().Render("  "+tile.id)
		}
		lines = append(lines, "  "+title)
		for _, tap := range tile.taps {
			lines = append(lines, "    "+tap.shell())
		}
	}
	first := listed[0]
	example := shellWord(first.called())
	if len(matching(all, first.called(), ownTile.names)) > 1 {
		example = shellWord(first.roomID) + " " + shellWord(first.id)
	}
	return append(lines, "", colors.quiet().Render("Tap one with ")+"fresence act "+example+" "+first.taps[0].shell())
}

func printActed(out output, tile string, ok json.RawMessage) error {
	var result protocol.ApiResult
	if err := decode(ok, &result); err != nil {
		return err
	}
	elsewhere := isSet(result.DrawnElsewhere)
	var text string
	if out.term != nil {
		colors := out.term.colors()
		text = colors.reply(colors.good, "Done", strong.Render(tile), "", "")
		if elsewhere {
			text = colors.reply(colors.held, "Done", strong.Render(tile), "drawn by another device of yours", "It changes once that device draws it")
		}
	} else if elsewhere {
		text = tile + ": done, drawn by another device of yours\n"
	}
	_, err := fmt.Fprint(out, text)
	return err
}
