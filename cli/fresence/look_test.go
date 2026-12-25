//go:build linux

package main

import (
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/x/ansi"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

var testNow = time.Date(2026, 12, 22, 18, 1, 0, 0, time.UTC)

func testTerminal(width int) *terminal {
	return &terminal{
		size:     func() (int, int) { return width, 40 },
		dark:     func() bool { return true },
		now:      func() time.Time { return testNow },
		pictures: func() tea.ImageSupportMsg { return tea.ImageSupportMsg{Protocol: tea.ImageProtocolHalfBlocks} },
	}
}

func invokeInTerminal(t *testing.T, width int, reply string, args ...string) (stdout, stderr string) {
	t.Helper()
	return invokeOn(t, testTerminal(width), reply, args...)
}

func invokeOn(t *testing.T, screen *terminal, reply string, args ...string) (stdout, stderr string) {
	t.Helper()
	dir := shortRuntimeDir(t)
	listen(t, dir, apiSocket, reply)
	var out, errOut strings.Builder
	screen.program = []tea.ProgramOption{tea.WithOutput(&out), tea.WithInput(nil), tea.WithoutSignals()}
	run(args, dir, output{Writer: &out, term: screen}, output{Writer: &errOut, term: screen})
	return out.String(), errOut.String()
}

func TestGetInATerminalOfFewColours(t *testing.T) {
	t.Parallel()
	got, _ := invokeInTerminal(t, 90, example(t, "ApiReply/get"), "get")
	want := strings.TrimPrefix(`
Friends  2 of 3 online

Me  you
▎ CI       █████░░░░░  passed · main
▎ battery  ████████░░  75% · charging
▎ disk     █████░░░░░  500 B of 1.0 KB
▎ steps    █████░░░░░  4200 of 8000
▎ sleep    7 h 15 min
▎ timer    ░░░░░░░░░░  in 59 min

Theo
▎ Pixel     ████████░░  75%
▎ desk cpu  ███░░░░░░░  25%
▎ music     Teardrop · Massive Attack
▎           ━━━━━───────────────────  1:12 / 5:30
▎ game      Hades · 1 min
▎ weather   Riga  -4° · snow
▎ air       AQI 42
▎ flight    BTI123 · cruise
▎ chess     theo  1500 · blitz
▎ clock     20:01
▎ note      back at nine
▎ photos    1 · 17 h 59 min left
▎ clips     1 · 17 h 59 min left

Kit  closed · "asleep"
`, "\n")
	if plain := ansi.Strip(got); plain != want {
		t.Fatalf("want:\n%s\ngot:\n%s", want, plain)
	}
	if got == ansi.Strip(got) {
		t.Fatal("no colour")
	}
}

func colourful(width int) *terminal {
	screen := testTerminal(width)
	screen.blocks = true
	return screen
}

func TestGetPaintsCardsSideBySide(t *testing.T) {
	t.Parallel()
	got, _ := invokeOn(t, colourful(120), example(t, "ApiReply/get"), "get")
	plain := ansi.Strip(got)
	var names string
	for line := range strings.Lines(plain) {
		if strings.Contains(line, "Me you") {
			names = line
		}
	}
	if !strings.Contains(names, "Theo  ") || strings.Contains(names, "online") || !strings.Contains(names, `Kit closed · "asleep"`) {
		t.Fatalf("the three cards are not in one row:\n%s", plain)
	}
	for _, text := range []string{"4200 of 8000", "Teardrop", "Hades", "back at nine"} {
		if !strings.Contains(plain, text) {
			t.Errorf("no %q in\n%s", text, plain)
		}
	}
}

func TestJSONFlagKeepsJSONInATerminal(t *testing.T) {
	t.Parallel()
	got, _ := invokeInTerminal(t, 90, `{"Ok":{"rooms":[]}}`, "get", "--json")
	if got != "{\"rooms\":[]}\n" {
		t.Fatalf("%q", got)
	}
}

func bothLooks(width int) map[string]*terminal {
	return map[string]*terminal{"lines": testTerminal(width), "cards": colourful(width)}
}

func TestFriendsTextCannotDriveTheTerminal(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R\u001b]0;pwned\u0007","people":[{"id":"2","name":"A\u009b2J\nB\u202e","online":true,` +
		`"note":"\u001b[31mred","tiles":[{"type":"text","label":"x\r","text":"one\ntwo\u001b[2J"}]}]}]}}`
	for look, screen := range bothLooks(90) {
		got, _ := invokeOn(t, screen, reply, "get")
		for _, bad := range []string{"\x1b]", "\x1b[2J", "\x1b[31m", "\u009b", "\u202e", "\r", "\a"} {
			if strings.Contains(got, bad) {
				t.Errorf("%s: %q in %q", look, bad, got)
			}
		}
		if !strings.Contains(ansi.Strip(got), "one two") {
			t.Errorf("%s: a line break in a text is not a space: %q", look, got)
		}
	}
}

func TestLongTextStaysInTheWidth(t *testing.T) {
	t.Parallel()
	long := strings.Repeat("длинное имя 漢字 👩‍👩‍👧 ", 12)
	reply := `{"Ok":{"rooms":[{"id":"1","name":"` + long + `","people":[{"id":"2","name":"` + long + `","online":true,"tiles":[` +
		`{"type":"value","label":"` + long + `","text":"` + long + `","fill":0.4},` +
		`{"type":"media","title":"` + long + `","length_s":300,"position_s":20}]}]}]}}`
	for _, width := range []int{1, 20, 37, 54, 90} {
		for look, screen := range bothLooks(width) {
			got, _ := invokeOn(t, screen, reply, "get")
			help, _ := invokeOn(t, screen, reply, "help")
			for line := range strings.Lines(got + help) {
				if cells := lipgloss.Width(strings.TrimSuffix(line, "\n")); cells > width {
					t.Errorf("%s: %d cells in %d: %q", look, cells, width, ansi.Strip(line))
				}
			}
		}
	}
}

func TestANarrowListDropsTheBarBeforeTheValue(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R","people":[{"id":"2","name":"A","online":true,"tiles":[` +
		`{"type":"value","label":"disk","text":"500 of 1000 GB","fill":0.5}]}]}]}}`
	got, _ := invokeInTerminal(t, 24, reply, "get")
	if plain := ansi.Strip(got); !strings.Contains(plain, "▎ disk  500 of 1000 GB\n") {
		t.Fatalf("%q", plain)
	}
}

func TestRepliesInATerminal(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		args  []string
		reply string
		want  string
	}{
		"on the card":  {[]string{"set", "build", "passed", "--ttl", "2h"}, `{"Ok":{"on_card":true,"hidden":false}}`, "● On your card  build  passed   until 20:01\n"},
		"next day":     {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":true,"hidden":false}}`, "● On your card  build  passed   until Wed 18:01\n"},
		"no expiry":    {[]string{"set", "build", "passed", "--ttl", "0"}, `{"Ok":{"on_card":true,"hidden":false}}`, "● On your card  build  passed   until you clear it\n"},
		"value json":   {[]string{"set", "disk", "--json", `{"text":"71%","fill":0.7}`, "--ttl", "1h"}, `{"Ok":{"on_card":true}}`, "● On your card  disk  71%   until 19:01\n"},
		"off the card": {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":false}}`, "● Saved         build  passed   not on your card yet\n                Add it in the card editor, under From scripts\n"},
		"incognito":    {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":true,"hidden":true}}`, "● Saved         build  passed   hidden while you are incognito\n"},
		"clear":        {[]string{"clear", "build"}, `{"Ok":{}}`, "● Cleared       build\n"},
		"act":          {[]string{"act", "9f1c", "cup", "reset"}, `{"Ok":{}}`, "● Done          cup\n"},
		"elsewhere": {
			[]string{"act", "9f1c", "cup", "reset"},
			`{"Ok":{"drawn_elsewhere":true}}`,
			"● Done          cup   drawn by another device of yours\n                It changes once that device draws it\n",
		},
		"act refused": {
			[]string{"act", "9f1c", "cup", "reset"},
			`{"Err":{"code":"act_refused","message":"the tile does not take this act"}}`,
			"● Not done      The tile does not take this act\n                fresence act lists what can be tapped\n",
		},
		"no values": {[]string{"set"}, `{"Ok":{"values":[]}}`, "Nothing is set. Try fresence set build passed\n"},
		"values": {
			[]string{"set"},
			example(t, "ApiReply/values"),
			"build    █████░░░░░  passed · main · on your card, until 20:00\n" +
				"release  in 59 min · not on your card yet\n\nAdd it in the card editor, under From scripts\n",
		},
		"taps": {
			[]string{"act"},
			example(t, "ApiReply/get-scenes"),
			"Friends  9f1c\n  Coffee  cup\n    pick calm\n    add 1\n\nTap one with fresence act Coffee pick calm\n",
		},
		"no taps":      {[]string{"act"}, `{"Ok":{"rooms":[]}}`, "Nothing to tap: only custom tiles of your own card take taps\n"},
		"set usage":    {[]string{"set", "build"}, `{}`, "● Not set       Set takes a name and either one text or --json\n                Try fresence set --help\n"},
		"refused name": {[]string{"set", "My Build!", "ok"}, `{"Err":{"code":"invalid_name","message":"a name is up to 32 of a-z, 0-9, - and _"}}`, "● Not set       A name is up to 32 of a-z, 0-9, - and _\n                Try fresence set my-build\n"},
		"no such name": {[]string{"set", "漢字", "ok"}, `{"Err":{"code":"invalid_name","message":"a name is up to 32 of a-z, 0-9, - and _"}}`, "● Not set       A name is up to 32 of a-z, 0-9, - and _\n"},
		"too long":     {[]string{"set", "build", "long"}, `{"Err":{"code":"invalid_value","message":"invalid value"}}`, "● Not set       Invalid value\n                A text or subtext is at most 200 bytes, a fill is from 0 to 1\n"},
		"usage":        {[]string{"post"}, `{}`, "● Error         Unknown command \"post\"\n                Try fresence --help\n"},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			stdout, stderr := invokeInTerminal(t, 90, c.reply, c.args...)
			if got := ansi.Strip(stdout + stderr); got != c.want {
				t.Fatalf("want %q\ngot  %q", c.want, got)
			}
		})
	}
}

func TestACustomTileShowsItsTexts(t *testing.T) {
	t.Parallel()
	got, errOut := invokeInTerminal(t, 90, example(t, "ApiReply/get-scenes"), "get")
	if errOut != "" || !strings.Contains(ansi.Strip(got), "▎ Coffee  3 cups\n") {
		t.Fatalf("%q %q", ansi.Strip(got), errOut)
	}
}

func TestACustomTileDoesNotRepeatItsLabel(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R","people":[{"id":"2","name":"A","online":true,"tiles":[` +
		`{"type":"scene","id":"x","label":"GPU","scene":{"width":1,"height":1,"plate":"p","nodes":[{"text":{"text":"GPU"}},{"text":{"text":"34%"}}]}}]}]}]}}`
	got, _ := invokeInTerminal(t, 90, reply, "get")
	if plain := ansi.Strip(got); !strings.Contains(plain, "▎ GPU  34%\n") {
		t.Fatalf("%q", plain)
	}
}

func TestACustomTileWithoutTextIsStillListed(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R","people":[{"id":"2","name":"A","online":true,"tiles":[` +
		`{"type":"scene","id":"x","label":"Plant","scene":{"width":1,"height":1,"plate":"p","nodes":[]}},{"type":"scene","id":"y"}]}]}]}}`
	got, _ := invokeInTerminal(t, 90, reply, "get")
	if plain := ansi.Strip(got); !strings.Contains(plain, "▎ Plant  custom tile\n▎ tile   custom tile\n") {
		t.Fatalf("%q", plain)
	}
}

func TestClocksOfAScene(t *testing.T) {
	t.Parallel()
	at := func(d time.Duration) string { return strconv.FormatInt(testNow.Add(d).UnixMilli(), 10) }
	for text, want := range map[string]string{
		"{until:" + at(90*time.Second) + ":ms}":          "1:30",
		"done in {until:" + at(125*time.Minute) + ":hm}": "done in 2:05",
		"{until:" + at(25*time.Hour) + ":d} days":        "2 days",
		"{until:" + at(-time.Hour) + ":ms}":              "0:00",
		"{since:" + at(-61*time.Second) + ":ms}":         "1:01",
		"{until:1:week}":                                 "{until:1:week}",
	} {
		if got := withClocks(text, testNow); got != want {
			t.Errorf("%s: want %q, got %q", text, want, got)
		}
	}
}

func TestALongTitleLeavesRoomForTheArtistAndPaused(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R","people":[{"id":"2","name":"A","online":true,"tiles":[` +
		`{"type":"media","title":"` + strings.Repeat("long title ", 20) + `","artist":"Massive Attack","playing":false}]}]}]}}`
	got, _ := invokeInTerminal(t, 60, reply, "get")
	if !strings.Contains(ansi.Strip(got), "… · Massive Attack · paused\n") {
		t.Fatalf("%q", ansi.Strip(got))
	}
}

func TestAnEmptyPlayerSaysNothingPlaying(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"rooms":[{"id":"1","name":"R","people":[{"id":"2","name":"A","online":true,"tiles":[{"type":"media","stale":true}]}]}]}}`
	for look, screen := range bothLooks(60) {
		got, _ := invokeOn(t, screen, reply, "get")
		if !strings.Contains(ansi.Strip(got), "nothing playing") {
			t.Fatalf("%s: %q", look, ansi.Strip(got))
		}
	}
}

func TestTilesTakeTheFirstFreePlace(t *testing.T) {
	t.Parallel()
	sized := func(cols, rows int) shownTile {
		return shownTile{ApiTile: protocol.ApiTile{Cols: &cols, Rows: &rows}}
	}
	got := packed([]shownTile{sized(3, 1), sized(2, 2), sized(1, 1), sized(2, 1), sized(9, 1)})
	want := []image.Rectangle{
		image.Rect(0, 0, 3, 1),
		image.Rect(0, 1, 2, 3),
		image.Rect(3, 0, 4, 1),
		image.Rect(2, 1, 4, 2),
		image.Rect(0, 3, 4, 4),
	}
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Fatalf("want %v, got %v", want, got)
	}
}

func roomOf(people int) []protocol.ApiRoom {
	room := protocol.ApiRoom{ID: "1", Name: "R"}
	for i := range people {
		room.People = append(room.People, protocol.ApiPerson{ID: strconv.Itoa(i), Name: "person " + strconv.Itoa(i), Online: true})
	}
	return []protocol.ApiRoom{room}
}

func watchingIn(height int, rooms []protocol.ApiRoom) *watching {
	screen := testTerminal(80)
	screen.size = func() (int, int) { return 80, height }
	return newWatching(screen, rooms, screen.pictures())
}

func shownBy(w *watching) (first, last string) {
	lines := strings.Split(ansi.Strip(w.View().Content), "\n")
	return strings.TrimSpace(lines[0]), strings.TrimSpace(lines[len(lines)-1])
}

func TestALongListScrolls(t *testing.T) {
	t.Parallel()
	w := watchingIn(10, roomOf(20))
	for _, step := range []struct {
		keys          []rune
		first, footer string
	}{
		{nil, "R  20 of 20 online", "1-9 of 41"},
		{[]rune{tea.KeyDown, tea.KeyDown}, "person 0", "3-11 of 41"},
		{[]rune{'j', 'j', 'k'}, "", "4-12 of 41"},
		{[]rune{tea.KeyPgDown}, "person 5", "13-21 of 41"},
		{[]rune{tea.KeyPgUp, tea.KeyPgUp, tea.KeyUp}, "R  20 of 20 online", "1-9 of 41"},
		{[]rune{'G', tea.KeyDown}, "person 15", "33-41 of 41"},
		{[]rune{'g'}, "R  20 of 20 online", "1-9 of 41"},
		{[]rune{'x', 'й', tea.KeyEscape}, "R  20 of 20 online", "1-9 of 41"},
	} {
		for _, key := range step.keys {
			press := tea.KeyPressMsg{Code: key}
			if key < tea.KeyExtended {
				press.Text = string(key)
			}
			w.Update(press)
		}
		if first, footer := shownBy(w); first != step.first || footer != step.footer {
			t.Errorf("after %q: %q, %q", step.keys, first, footer)
		}
	}
}

func TestAShorterListScrollsBack(t *testing.T) {
	t.Parallel()
	w := watchingIn(10, roomOf(20))
	w.Update(tea.KeyPressMsg{Code: 'G', Text: "G"})
	w.Update(roomsMsg(roomOf(1)))
	if first, last := shownBy(w); first != "R  1 of 1 online" || strings.Contains(last, " of 41") {
		t.Fatalf("%q %q", first, last)
	}
}

func TestAResizeReachesTheList(t *testing.T) {
	t.Parallel()
	w := watchingIn(10, roomOf(20))
	w.Update(tea.WindowSizeMsg{Width: 80, Height: 60})
	if first, last := shownBy(w); first != "R  20 of 20 online" || strings.Contains(last, " of 41") {
		t.Fatalf("%q %q", first, last)
	}
}

func drawnPNG(t *testing.T, dir, name string) string {
	t.Helper()
	path := filepath.Join(dir, name)
	file, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	picture := image.NewNRGBA(image.Rect(0, 0, 8, 8))
	picture.Set(1, 1, color.White)
	if err := png.Encode(file, picture); err != nil {
		t.Fatal(err)
	}
	return path
}

func withPhotos(tile string, posts ...string) []protocol.ApiRoom {
	rooms := roomOf(1)
	photos := protocol.ApiTile{Type: "photos", Picture: &protocol.ApiPicture{Path: tile}}
	for i, post := range posts {
		at := testNow.Add(time.Duration(i) * time.Minute)
		photos.Items = append(photos.Items, protocol.ApiItem{Path: &post, PostedAt: &at})
	}
	rooms[0].People[0].Tiles = []protocol.ApiTile{photos}
	return rooms
}

func TestANewPhotoArrivesOnceItsTileIsDrawn(t *testing.T) {
	t.Parallel()
	dir := t.TempDir()
	before, after := drawnPNG(t, dir, "before.png"), drawnPNG(t, dir, "after.png")
	screen := colourful(80)
	now := testNow
	screen.now = func() time.Time { return now }
	w := newWatching(screen, withPhotos(before, "one"), tea.ImageSupportMsg{Protocol: tea.ImageProtocolKitty, CellWidth: 10, CellHeight: 20})

	title := func() string { return ansi.Strip(w.View().Content) }
	if strings.Contains(title(), "new photo") {
		t.Fatal("a photo from before the start is news")
	}
	w.Update(roomsMsg(withPhotos(before, "one", "two")))
	if strings.Contains(title(), "new photo") {
		t.Fatal("news while the tile still has the old picture")
	}
	w.Update(roomsMsg(withPhotos(after, "one", "two")))
	if !strings.Contains(title(), "new photo") || !w.animating {
		t.Fatalf("no news:\n%s", title())
	}
	now = now.Add(newsLasts)
	w.Update(frameMsg(now))
	if strings.Contains(title(), "new photo") || w.animating {
		t.Fatalf("the news stay:\n%s", title())
	}
	w.Update(roomsMsg(withPhotos(after, "one", "two")))
	if strings.Contains(title(), "new photo") {
		t.Fatal("the same photo is news twice")
	}
}

func TestPicturesAreNotDrawnInASynchronizedUpdate(t *testing.T) {
	t.Parallel()
	if unsynchronized(nil, tea.ModeReportMsg{Mode: ansi.ModeSynchronizedOutput, Value: ansi.ModeReset}) != nil {
		t.Error("Bubble Tea still learns of synchronized output")
	}
	other := tea.ModeReportMsg{Mode: ansi.ModeUnicodeCore, Value: ansi.ModeReset}
	if unsynchronized(nil, other) != tea.Msg(other) {
		t.Error("another report is lost")
	}
}

func TestQuitKeyRestoresTheScreen(t *testing.T) {
	t.Parallel()
	dir := shortRuntimeDir(t)
	listener, err := new(net.ListenConfig).Listen(t.Context(), "unix", filepath.Join(dir, appDir, apiSocket))
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	go func() {
		conn, err := listener.Accept()
		if err != nil {
			return
		}
		conn.Write([]byte(`{"Ok":{"rooms":[]}}` + "\n"))
		<-t.Context().Done()
		conn.Close()
	}()
	screen := testTerminal(90)
	keys, press := io.Pipe()
	defer press.Close()
	go press.Write([]byte("q"))
	var out, errOut strings.Builder
	screen.program = []tea.ProgramOption{tea.WithInput(keys), tea.WithOutput(&out), tea.WithoutSignals()}
	code := run([]string{"watch"}, dir, output{Writer: &out, term: screen}, output{Writer: &errOut, term: screen})
	if code != exitOK || !leftTheScreen(out.String()) || errOut.String() != "" {
		t.Fatalf("%d %q %q", code, out.String(), errOut.String())
	}
}

func leftTheScreen(written string) bool {
	entered, left := strings.LastIndex(written, ansi.SetModeAltScreenSaveCursor), strings.LastIndex(written, ansi.ResetModeAltScreenSaveCursor)
	return entered >= 0 && left > entered
}

func TestWatchRestoresTheScreenWhenTheAppGoes(t *testing.T) {
	t.Parallel()
	got, stderr := invokeInTerminal(t, 90, `{"Ok":{"rooms":[]}}`, "watch")
	if !leftTheScreen(got) || !strings.HasPrefix(ansi.Strip(stderr), "● Error") {
		t.Fatalf("%q %q", got, stderr)
	}
}
