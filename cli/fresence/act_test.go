//go:build linux

package main

import (
	"strings"
	"testing"
)

const ownCard = `{"Ok":{"rooms":[
	{"id":"9f1c","name":"Friends","people":[
		{"id":"1","name":"Me","me":true,"online":true,"tiles":[
			{"type":"scene","id":"cup","name":"Coffee","scene":{"width":1,"height":1,"plate":"p","nodes":[
				{"id":"a","tap":{"act":"add","number":1}},
				{"id":"b","group":{"children":[{"id":"c","tap":{"act":"add","number":1}},{"id":"d","tap":{"act":"reset"}}]}},
				{"id":"e","clip":{"id":"f","tap":{"act":"size","text":"5"}}}
			],"back":{"plate":"p","nodes":[{"id":"g","tap":{"act":"say","text":"it's hot"}}]}}},
			{"type":"scene","id":"mood","scene":{"width":1,"height":1,"plate":"p","nodes":[],"tap":{"act":"pick","text":"calm"}}},
			{"type":"scene","id":"still","scene":{"width":1,"height":1,"plate":"p","nodes":[]}}]},
		{"id":"2","name":"Theo","online":true,"tiles":[
			{"type":"scene","id":"theirs","scene":{"width":1,"height":1,"plate":"p","nodes":[],"tap":{"act":"x"}}}]}]},
	{"id":"77aa","name":"Work","people":[
		{"id":"1","name":"Me","me":true,"online":true,"tiles":[
			{"type":"scene","id":"mood","scene":{"width":1,"height":1,"plate":"p","nodes":[],"tap":{"act":"pick","text":"calm"}}}]}]}
]}}`

func TestActListsTheTapsAsLinesToRun(t *testing.T) {
	t.Parallel()
	cup := `fresence act 9f1c cup add 1
fresence act 9f1c cup reset
fresence act 9f1c cup size '"5"'
fresence act 9f1c cup say 'it'\''s hot'
`
	for name, c := range map[string]struct {
		args []string
		want string
	}{
		"everything":     {[]string{"act"}, cup + "fresence act 9f1c mood pick calm\nfresence act 77aa mood pick calm\n"},
		"room by name":   {[]string{"act", "work"}, "fresence act 77aa mood pick calm\n"},
		"tile by name":   {[]string{"act", "coffee"}, cup},
		"room and tile":  {[]string{"act", "Friends", "mood"}, "fresence act 9f1c mood pick calm\n"},
		"nothing to tap": {[]string{"act", "still"}, ""},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{ownCard}, c.args...)
			if got.code != exitOK || got.stdout != c.want || got.stderr != "" {
				t.Fatalf("want %q\ngot  %+v", c.want, got)
			}
		})
	}
}

func TestActTakesNamesAndLeavesTheOnlyRoomOut(t *testing.T) {
	t.Parallel()
	unknown := example(t, "ApiReply/error-unknown-tile")
	for name, c := range map[string]struct {
		args []string
		want string
	}{
		"no room":           {[]string{"act", "cup", "add", "1"}, `{"act":{"room":"9f1c","tile":"cup","act":"add","value":1}}`},
		"names":             {[]string{"act", "friends", "COFFEE", "add", "1"}, `{"act":{"room":"9f1c","tile":"cup","act":"add","value":1}}`},
		"names, bare act":   {[]string{"act", "work", "mood", "reset"}, `{"act":{"room":"77aa","tile":"mood","act":"reset"}}`},
		"no room, bare act": {[]string{"act", "coffee", "reset"}, `{"act":{"room":"9f1c","tile":"cup","act":"reset"}}`},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			connections := [][]string{{unknown}, {ownCard}, {`{"Ok":{}}`}}
			if len(c.args) < 4 {
				connections = connections[1:]
			}
			got := runAgainstEach(t, connections, c.args...)
			if got.code != exitOK || len(got.requests) != len(connections) {
				t.Fatalf("%+v", got)
			}
			assertSameJSON(t, c.want, got.requests[len(got.requests)-1])
		})
	}
}

func TestActOnATileOfTwoRoomsAsksForTheRoom(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{ownCard}, "act", "mood", "pick")
	if got.code != exitRefused || !strings.Contains(got.stderr, "9f1c mood (Friends), 77aa mood (Work)") {
		t.Fatalf("%+v", got)
	}
}

func TestAnUnknownTileIsNamedWithoutItsAct(t *testing.T) {
	t.Parallel()
	got := runAgainstEach(t, [][]string{{example(t, "ApiReply/error-unknown-tile")}, {ownCard}}, "act", "plant", "add", "1")
	if got.code != exitRefused || !strings.Contains(got.stderr, `matches "plant"`) {
		t.Fatalf("%+v", got)
	}
}

func TestActOnAFriendsTileIsUnknown(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{ownCard}, "act", "theirs")
	if got.code != exitRefused || !strings.Contains(got.stderr, "unknown_tile") {
		t.Fatalf("%+v", got)
	}
}

func TestCompletionWords(t *testing.T) {
	t.Parallel()
	values := example(t, "ApiReply/values")
	for name, c := range map[string]struct {
		reply string
		words []string
		want  string
	}{
		"commands":        {"", []string{""}, "get watch set clear act version doctor help"},
		"flags":           {"", []string{"set", "build", "--"}, "--ttl --json --view --color --of --mood --help"},
		"set names":       {values, []string{"set", ""}, "build release"},
		"after a ttl":     {values, []string{"set", "--ttl", "2h", ""}, "build release"},
		"ttl itself":      {"", []string{"set", "--ttl", ""}, ""},
		"set text":        {"", []string{"set", "build", ""}, ""},
		"clear":           {values, []string{"clear", "b"}, "build release"},
		"help":            {"", []string{"help", ""}, "get watch set clear act version doctor help"},
		"act start":       {ownCard, []string{"act", ""}, "9f1c 77aa cup"},
		"act in a room":   {ownCard, []string{"act", "Friends", ""}, "cup mood"},
		"act of a tile":   {ownCard, []string{"act", "cup", ""}, "add reset size say"},
		"act value":       {ownCard, []string{"act", "9f1c", "cup", "add", ""}, "1"},
		"act is complete": {ownCard, []string{"act", "9f1c", "cup", "add", "1", ""}, ""},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{c.reply}, append([]string{completeCommand}, c.words...)...)
			var words []string
			for line := range strings.Lines(got.stdout) {
				word, _, _ := strings.Cut(line, "\t")
				words = append(words, word)
			}
			if found := strings.Join(words, " "); found != c.want || got.code != exitOK || got.stderr != "" {
				t.Fatalf("want %q, got %q, %+v", c.want, found, got)
			}
		})
	}
}

func TestCompletionIsSilentWithoutTheApp(t *testing.T) {
	t.Parallel()
	got := invoke(shortRuntimeDir(t), completeCommand, "act", "")
	if got.code != exitOK || got.stdout != "" || got.stderr != "" {
		t.Fatalf("%+v", got)
	}
}
