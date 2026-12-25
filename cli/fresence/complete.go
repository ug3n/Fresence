//go:build linux

package main

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

// Keep in agreement with packaging/completions, whose scripts pass the words up to the cursor.
const completeCommand = "__complete"

type candidate struct{ word, what string }

func complete(runtimeDir string, words []string, out output) {
	for _, c := range candidates(runtimeDir, words) {
		fmt.Fprintf(out, "%s\t%s\n", printableText(c.word), printableText(c.what))
	}
}

func candidates(runtimeDir string, words []string) []candidate {
	if len(words) < 2 {
		return verbCandidates()
	}
	v := findVerb(words[0])
	if v == nil {
		return nil
	}
	before, current := words[1:len(words)-1], words[len(words)-1]
	if v.name == "act" {
		return slices.Compact(actCandidates(runtimeDir, before))
	}
	positional, _, err := splitFlags(before, v.flags)
	switch {
	case err != nil:
		return nil
	case strings.HasPrefix(current, "-"):
		return flagCandidates(v.flags)
	case len(positional) > 0:
		return nil
	case v.name == "help":
		return verbCandidates()
	case v.name == "set" || v.name == "clear":
		return valueCandidates(runtimeDir)
	}
	return nil
}

func verbCandidates() []candidate {
	found := make([]candidate, 0, len(verbs))
	for _, v := range verbs {
		found = append(found, candidate{v.name, v.what})
	}
	return found
}

func flagCandidates(flags []option) []candidate {
	found := make([]candidate, 0, len(flags)+1)
	for _, f := range flags {
		found = append(found, candidate{f.name, f.what})
	}
	return append(found, candidate{"--help", "more about this command"})
}

func valueCandidates(runtimeDir string) []candidate {
	var result protocol.ApiResult
	err := exchange(runtimeDir, protocol.ApiRequest{Values: &protocol.ApiEmpty{}}, func(ok json.RawMessage) error {
		return decode(ok, &result)
	})
	if err != nil {
		return nil
	}
	found := make([]candidate, 0, len(result.Values))
	for _, value := range result.Values {
		found = append(found, candidate{value.Name, str(value.Value.Text)})
	}
	return found
}

func actCandidates(runtimeDir string, before []string) []candidate {
	tiles, err := ownTiles(runtimeDir)
	if err != nil {
		return nil
	}
	tiles = slices.DeleteFunc(tiles, func(t ownTile) bool { return len(t.taps) == 0 })
	if len(before) == 0 {
		return append(roomCandidates(tiles), tileCandidates(tiles)...)
	}
	if inRoom := matching(tiles, before[0], ownTile.room); len(inRoom) > 0 {
		if len(before) == 1 {
			return tileCandidates(inRoom)
		}
		return tapCandidates(matching(inRoom, before[1], ownTile.names), before[2:])
	}
	return tapCandidates(matching(tiles, before[0], ownTile.names), before[1:])
}

func roomCandidates(tiles []ownTile) []candidate {
	found := make([]candidate, 0, len(tiles))
	for _, tile := range tiles {
		found = append(found, candidate{tile.roomID, tile.roomName})
	}
	return found
}

func tileCandidates(tiles []ownTile) []candidate {
	var found []candidate
	for _, tile := range tiles {
		if len(matching(tiles, tile.id, ownTile.names)) == 1 {
			found = append(found, candidate{tile.id, tile.name})
		}
	}
	return found
}

func tapCandidates(tiles []ownTile, before []string) []candidate {
	var found []candidate
	for _, tile := range tiles {
		for _, tap := range tile.taps {
			switch {
			case len(before) == 0:
				found = append(found, candidate{tap.act, "a tap of the tile"})
			case len(before) == 1 && before[0] == tap.act && tap.value != "":
				found = append(found, candidate{tap.value, "value of " + tap.act})
			}
		}
	}
	return found
}
