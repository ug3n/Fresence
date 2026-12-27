//go:build linux

package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
)

type result struct {
	code           int
	stdout, stderr string
	requests       []string
}

// A unix socket path is at most 108 bytes, which t.TempDir with a test name can exceed.
func shortRuntimeDir(t *testing.T) string {
	t.Helper()
	dir, err := os.MkdirTemp("", "fr") //nolint:usetesting
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.RemoveAll(dir) })
	if err := os.Mkdir(filepath.Join(dir, appDir), 0o700); err != nil {
		t.Fatal(err)
	}
	return dir
}

func listen(t *testing.T, runtimeDir, socket string, replies ...string) <-chan string {
	t.Helper()
	return serve(t, runtimeDir, socket, replies)
}

func serve(t *testing.T, runtimeDir, socket string, connections ...[]string) <-chan string {
	t.Helper()
	listener, err := new(net.ListenConfig).Listen(t.Context(), "unix", filepath.Join(runtimeDir, appDir, socket))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	requests := make(chan string, len(connections))
	go func() {
		for _, replies := range connections {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			line, _ := bufio.NewReader(conn).ReadString('\n')
			requests <- strings.TrimSuffix(line, "\n")
			for _, reply := range replies {
				conn.Write([]byte(strings.ReplaceAll(reply, "\n", "") + "\n"))
			}
			conn.Close()
		}
	}()
	return requests
}

func runAgainst(t *testing.T, replies []string, args ...string) result {
	t.Helper()
	return runAgainstEach(t, [][]string{replies}, args...)
}

func runAgainstEach(t *testing.T, connections [][]string, args ...string) result {
	t.Helper()
	dir := shortRuntimeDir(t)
	requests := serve(t, dir, apiSocket, connections...)
	got := invoke(dir, args...)
	for len(requests) > 0 {
		got.requests = append(got.requests, <-requests)
	}
	return got
}

func invoke(runtimeDir string, args ...string) result {
	var stdout, stderr strings.Builder
	code := run(args, runtimeDir, output{Writer: &stdout}, output{Writer: &stderr})
	return result{code: code, stdout: stdout.String(), stderr: stderr.String()}
}

func example(t *testing.T, name string) string {
	t.Helper()
	data, err := os.ReadFile(filepath.Join("../../protocol/json/examples/local_api", name+".json"))
	if err != nil {
		t.Fatal(err)
	}
	return strings.TrimSpace(string(data))
}

func assertSameJSON(t *testing.T, want, got string) {
	t.Helper()
	var w, g any
	if err := json.Unmarshal([]byte(want), &w); err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal([]byte(got), &g); err != nil {
		t.Fatalf("%q: %v", got, err)
	}
	if !reflect.DeepEqual(w, g) {
		t.Fatalf("want %s\ngot  %s", want, got)
	}
}

func TestRequestsMatchSharedExamples(t *testing.T) {
	t.Parallel()
	for name, args := range map[string][]string{
		"get":          {"get"},
		"get-scenes":   {"get", "--scenes"},
		"watch":        {"watch"},
		"watch-scenes": {"watch", "--json", "--scenes"},
		"version":      {"version"},
		"doctor":       {"doctor"},
		"clear":        {"clear", "build"},
		"set":          {"set", "build", "passed"},
		"set-bytes":    {"set", "disk_1", "--json", `{"text":"41 GB","subtext":"free","fill":0.5,"parts":[0.25,0.25],"used_bytes":500,"total_bytes":1000}`, "--ttl", "0"},
		"act":          {"act", "9f1c", "cup", "add", "1"},
		"act-bare":     {"act", "9f1c", "cup", "reset"},
		"act-word":     {"act", "9f1c", "mood", "pick", "calm"},
		"values":       {"set"},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{`{"Ok":{"version":"1"}}`}, args...)
			if len(got.requests) != 1 {
				t.Fatalf("no request: %+v", got)
			}
			assertSameJSON(t, example(t, "ApiRequest/"+name), got.requests[0])
		})
	}
}

func TestPicturesAreAskedForOnlyWithTheFlag(t *testing.T) {
	t.Parallel()
	for request, args := range map[string][]string{
		`{"get":{}}`:                                {"get"},
		`{"get":{"scenes":true}}`:                   {"get", "--scenes"},
		`{"get":{"pictures":true}}`:                 {"get", "--pictures"},
		`{"watch":{}}`:                              {"watch", "--json"},
		`{"watch":{"pictures":true}}`:               {"watch", "--pictures"},
		`{"watch":{"scenes":true,"pictures":true}}`: {"watch", "--json", "--scenes", "--pictures"},
	} {
		t.Run(strings.Join(args, " "), func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{`{"Ok":{"rooms":[]}}`}, args...)
			if len(got.requests) != 1 {
				t.Fatalf("no request: %+v", got)
			}
			assertSameJSON(t, request, got.requests[0])
		})
	}
}

func TestSetArguments(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		args []string
		want string
	}{
		"slots without a text":  {[]string{"set", "mc", "--of", "3/20", "--color", "tertiary"}, `{"set":{"name":"mc","value":{"color":"tertiary","count":3,"max":20},"ttl_s":86400}}`},
		"agent":                 {[]string{"set", "claude", "waiting for me", "--view", "agent", "--mood", "waiting"}, `{"set":{"name":"claude","value":{"mood":"waiting","text":"waiting for me","view":"agent"},"ttl_s":86400}}`},
		"ttl after the text":    {[]string{"set", "pulse", "72", "--ttl", "2m"}, `{"set":{"name":"pulse","value":{"text":"72"},"ttl_s":120}}`},
		"attached ttl":          {[]string{"set", "--ttl=1h30m", "pulse", "72"}, `{"set":{"name":"pulse","value":{"text":"72"},"ttl_s":5400}}`},
		"negative number":       {[]string{"set", "temp", "-5"}, `{"set":{"name":"temp","value":{"text":"-5"},"ttl_s":86400}}`},
		"text that is a flag":   {[]string{"set", "args", "--", "--json"}, `{"set":{"name":"args","value":{"text":"--json"},"ttl_s":86400}}`},
		"json passed unchanged": {[]string{"set", "build", "--json", "{\n  \"color\": \"red\"\n}"}, `{"set":{"name":"build","value":{"color":"red"},"ttl_s":86400}}`},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{`{"Ok":{"on_card":true,"hidden":false}}`}, c.args...)
			if got.code != exitOK || got.stdout != "" || len(got.requests) != 1 {
				t.Fatalf("%+v", got)
			}
			assertSameJSON(t, c.want, got.requests[0])
		})
	}
}

func TestActValueIsANumberOrAText(t *testing.T) {
	t.Parallel()
	for arg, want := range map[string]string{
		"1.5":    `1.5`,
		"-2":     `-2`,
		`"5"`:    `"5"`,
		"+1":     `"+1"`,
		"05":     `"05"`,
		"true":   `"true"`,
		"null":   `"null"`,
		"--json": `"--json"`,
		"":       `""`,
	} {
		t.Run(arg, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{example(t, "ApiReply/act")}, "act", "r", "t", "pick", arg)
			if got.code != exitOK || len(got.requests) != 1 {
				t.Fatalf("%+v", got)
			}
			assertSameJSON(t, `{"act":{"room":"r","tile":"t","act":"pick","value":`+want+`}}`, got.requests[0])
		})
	}
}

func TestScenesReachThePipeAsSent(t *testing.T) {
	t.Parallel()
	reply := strings.ReplaceAll(example(t, "ApiReply/get-scenes"), "\n", "")
	got := runAgainst(t, []string{reply}, "get", "--scenes")
	if got.code != exitOK || got.stdout != strings.TrimSuffix(strings.TrimPrefix(reply, `{"Ok":`), "}")+"\n" {
		t.Fatalf("%+v", got)
	}
}

func TestRefusedActExitsOne(t *testing.T) {
	t.Parallel()
	for reply, want := range map[string]string{
		"error-act-refused":  "fresence: act_refused: the tile did not take that tap\n",
		"error-unknown-tile": "fresence: unknown_tile: no such tile on your card\n",
	} {
		t.Run(reply, func(t *testing.T) {
			t.Parallel()
			refusal := []string{example(t, "ApiReply/"+reply)}
			got := runAgainstEach(t, [][]string{refusal, {example(t, "ApiReply/get-scenes")}, refusal}, "act", "9f1c", "cup", "add", "1")
			if got.code != exitRefused || got.stdout != "" || got.stderr != want {
				t.Fatalf("%+v", got)
			}
		})
	}
}

func TestOutput(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		args  []string
		reply string
		want  string
	}{
		"get":                {[]string{"get"}, `{"Ok":{"rooms":[],"new_field":1}}`, "{\"rooms\":[],\"new_field\":1}\n"},
		"version":            {[]string{"version"}, `{"Ok":{"version":"0.20.0"}}`, "fresence dev\napp 0.20.0\n"},
		"--version":          {[]string{"--version"}, `{"Ok":{"version":"0.20.0"}}`, "fresence dev\napp 0.20.0\n"},
		"set lists values":   {[]string{"set"}, `{"Ok":{"values":[],"new_field":1}}`, "{\"values\":[],\"new_field\":1}\n"},
		"clear":              {[]string{"clear", "build"}, `{"Ok":{}}`, ""},
		"set off the card":   {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":false,"hidden":false}}`, "build: saved, not on your card yet\n"},
		"set in incognito":   {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":true,"hidden":true}}`, "build: saved, hidden while you are incognito\n"},
		"set shown to rooms": {[]string{"set", "build", "passed"}, `{"Ok":{"on_card":true,"hidden":false}}`, ""},
		"act run":            {[]string{"act", "9f1c", "cup", "reset"}, `{"Ok":{}}`, ""},
		"act drawn elsewhere": {
			[]string{"act", "9f1c", "cup", "reset"},
			`{"Ok":{"drawn_elsewhere":true}}`,
			"cup: done, drawn by another device of yours\n",
		},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{c.reply}, c.args...)
			if got.code != exitOK || got.stdout != c.want || got.stderr != "" {
				t.Fatalf("%+v", got)
			}
		})
	}
}

func TestDoctorReportsWhatTheAppSawAndGivesEntriesToPaste(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{example(t, "ApiReply/doctor")}, "doctor")
	want := `fresence 0.20.0 on Linux, Hyprland
apps.json: ignored, not a list of entries, or an entry breaks a rule; the app log says which

Windows (Hyprland)
  firefox: Firefox, from the app catalog
  org.example.Notes: Notes, shortened from its class, no catalog or desktop entry matches
    {"id":"notes","name":"Notes","window_classes":["org.example.Notes"]}

Players (MPRIS)
  tunes: no entry matches
    {"id":"tunes","name":"Tunes","desktop":["tunes"],"player":"music"}

Games
  not supported on this system

To try an entry, add it to the list in apps.json in the Fresence config folder and restart the app.
`
	if got.code != exitOK || got.stdout != want || got.stderr != "" {
		t.Fatalf("%+v", got)
	}
}

func TestDoctorTellsNeverReadFromEmptyAndSaysAnIDIsWithheld(t *testing.T) {
	t.Parallel()
	reply := `{"Ok":{"version":"1","doctor":{"os":"Linux","local_apps":{"state":"absent"},` +
		`"windows":{"state":"answers","items":[{"ids":[],"name":"Mail","named_by":"catalog"},{"ids":[]}]},` +
		`"players":{"state":"failing","items":[]},"games":{"state":"answers"}}}}`
	got := runAgainst(t, []string{reply}, "doctor")
	want := `fresence 1 on Linux
apps.json: none

Windows
  one-site browser window (id withheld, it holds the address): Mail, from the app catalog
  one-site browser window (id withheld, it holds the address): no entry matches

Players
  the last read failed
  nothing seen since the app started

Games
  not read yet
`
	if got.code != exitOK || got.stdout != want || got.stderr != "" {
		t.Fatalf("%+v", got)
	}
}

func TestErrorReplyExitsOne(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{example(t, "ApiReply/error-unknown-name")}, "clear", "nope")
	if got.code != exitRefused || got.stdout != "" || got.stderr != "fresence: unknown_name: no value named nope\n" {
		t.Fatalf("%+v", got)
	}
}

func TestABugPrintsAFilledIssueLinkWithoutTheArguments(t *testing.T) {
	t.Parallel()
	for name, reply := range map[string]string{
		"the app failed":    `{"Err":{"code":"internal","message":"the app could not do that"}}`,
		"not JSON":          `{`,
		"neither Ok nor Er": `{}`,
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := runAgainst(t, []string{reply}, "set", "salary", "secret")
			link := got.stderr[strings.Index(got.stderr, "https://"):]
			if got.code != exitRefused || !strings.Contains(link, "logs=fresence+set%3A") || !strings.Contains(link, "version=dev") {
				t.Fatalf("%+v", got)
			}
			if strings.Contains(link, "salary") || strings.Contains(link, "secret") {
				t.Fatalf("the link carries the arguments: %s", link)
			}
		})
	}
}

func TestAnExpectedRefusalIsNoBugReport(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{example(t, "ApiReply/error-unknown-name")}, "clear", "nope")
	if strings.Contains(got.stderr, "https://") {
		t.Fatalf("%+v", got)
	}
}

func TestVersionAnswersWithoutTheApp(t *testing.T) {
	t.Parallel()
	got := invoke(shortRuntimeDir(t), "version")
	if got.code != exitOK || got.stdout != "fresence dev\n" || got.stderr != "" {
		t.Fatalf("%+v", got)
	}
}

func TestHelpIsAskedInEveryUsualWay(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		args []string
		want string
	}{
		"bare":            {nil, "Commands"},
		"help":            {[]string{"help"}, "Commands"},
		"-h":              {[]string{"-h"}, "Commands"},
		"get --help":      {[]string{"get", "--help"}, "fresence get  show"},
		"help set":        {[]string{"help", "set"}, "--ttl"},
		"after arguments": {[]string{"set", "build", "--help"}, "fresence set <name>"},
		"act -h":          {[]string{"act", "-h"}, `'"5"'`},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := invoke("", c.args...)
			if got.code != exitOK || !strings.Contains(got.stdout, c.want) || strings.Contains(got.stdout, "\x1b") || got.stderr != "" {
				t.Fatalf("%+v", got)
			}
		})
	}
	if got := runAgainst(t, []string{`{"Ok":{"on_card":true}}`}, "set", "args", "--", "--help"); len(got.requests) != 1 {
		t.Fatalf("a text after -- was taken for a flag: %+v", got)
	}
}

func TestOversizedRequestShowsTheReply(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{example(t, "ApiReply/error-too-long")}, "set", "log", strings.Repeat("a", 100_000))
	if got.code != exitRefused || !strings.Contains(got.stderr, "too_long") {
		t.Fatalf("%+v", got)
	}
}

func TestWatchPrintsEveryStateUntilTheStreamEnds(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{`{"Ok":{"rooms":[]}}`, `{"Ok":{"rooms":[{"id":"1"}]}}`}, "watch")
	if got.stdout != "{\"rooms\":[]}\n{\"rooms\":[{\"id\":\"1\"}]}\n" {
		t.Fatalf("%+v", got)
	}
	if got.code != exitNoSocket {
		t.Fatalf("%+v", got)
	}
}

func TestTooLongLaunchSocketPathIsTheOneTheAppPicks(t *testing.T) {
	t.Parallel()
	shared := t.TempDir()
	if err := os.Mkdir(filepath.Join(shared, fmt.Sprintf("%s-%d", appDir, os.Getuid())), 0o700); err != nil {
		t.Fatal(err)
	}
	got := launchSocketPath("/"+strings.Repeat("r", 108), shared)
	if filepath.Base(got) != "8128b6a89c40dc80.sock" {
		t.Fatal(got)
	}
}

// A killed app can still accept on desktop.sock after its API connection has dropped.
func TestKilledAppDoesNotReadAsAPIOff(t *testing.T) {
	t.Parallel()
	dir := shortRuntimeDir(t)
	listen(t, dir, launchSocket)
	listen(t, dir, apiSocket, `{"Ok":{"rooms":[]}}`)
	got := invoke(dir, "watch")
	if got.code != exitNoSocket || got.stderr != "fresence: the app closed the connection\n" {
		t.Fatalf("%+v", got)
	}
}

func TestOffLineReadsAsAPIOff(t *testing.T) {
	t.Parallel()
	got := runAgainst(t, []string{`{"Ok":{"rooms":[]}}`, example(t, "ApiReply/error-off")}, "watch")
	if got.code != exitNoSocket || got.stderr != "fresence: the local API is off\n" || got.stdout != "{\"rooms\":[]}\n" {
		t.Fatalf("%+v", got)
	}
}

func TestNoSocket(t *testing.T) {
	t.Parallel()
	t.Run("app not running", func(t *testing.T) {
		t.Parallel()
		got := invoke(shortRuntimeDir(t), "get")
		if got.code != exitNoSocket || got.stderr != "fresence: the app is not running\n" {
			t.Fatalf("%+v", got)
		}
	})
	t.Run("api off", func(t *testing.T) {
		t.Parallel()
		dir := shortRuntimeDir(t)
		launches := listen(t, dir, launchSocket)
		got := invoke(dir, "get")
		if got.code != exitNoSocket || !strings.Contains(got.stderr, "the local API is off (turn it on in Settings > Advanced > Local API)") {
			t.Fatalf("%+v", got)
		}
		if line := <-launches; line != "" {
			t.Fatalf("launch request %q", line)
		}
	})
	t.Run("no runtime directory", func(t *testing.T) {
		t.Parallel()
		got := invoke("", "get")
		if got.code != exitNoSocket || !strings.Contains(got.stderr, "XDG_RUNTIME_DIR is not set") {
			t.Fatalf("%+v", got)
		}
	})
	t.Run("runtime directory of another user", func(t *testing.T) {
		t.Parallel()
		if os.Getuid() == 0 {
			t.Skip("root owns /")
		}
		got := invoke("/", "get")
		if got.code != exitNoSocket || !strings.Contains(got.stderr, "another user") {
			t.Fatalf("%+v", got)
		}
	})
}

func TestWrongArgumentsExitTwo(t *testing.T) {
	t.Parallel()
	for name, args := range map[string][]string{
		"no such help":      {"help", "post"},
		"--json=yes":        {"get", "--json=yes"},
		"unknown command":   {"post"},
		"get with argument": {"get", "me"},
		"doctor with flag":  {"doctor", "--json"},
		"set without value": {"set", "build"},
		"two texts":         {"set", "build", "all", "green"},
		"unknown view":      {"set", "build", "passed", "--view", "pie"},
		"unknown color":     {"set", "build", "passed", "--color", "red"},
		"unknown mood":      {"set", "build", "passed", "--mood", "sad"},
		"over the slots":    {"set", "mc", "--of", "21/20"},
		"slots without all": {"set", "mc", "--of", "3"},
		"flag and json":     {"set", "build", "--json", "{}", "--color", "primary"},
		"text and json":     {"set", "build", "passed", "--json", "{}"},
		"broken json":       {"set", "build", "--json", "{text}"},
		"flag without arg":  {"set", "build", "passed", "--ttl"},
		"negative ttl":      {"set", "build", "passed", "--ttl", "-1m"},
		"ttl under second":  {"set", "build", "passed", "--ttl", "500ms"},
		"ttl without unit":  {"set", "build", "passed", "--ttl", "60"},
		"unknown flag":      {"set", "build", "passed", "--forever"},
		"clear two names":   {"clear", "a", "b"},
		"watch with a name": {"watch", "--scenes", "me"},
		"act two values":    {"act", "9f1c", "cup", "add", "1", "2"},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			got := invoke("", args...)
			if got.code != exitUsage || got.stdout != "" || !strings.Contains(got.stderr, "usage:") {
				t.Fatalf("%+v", got)
			}
		})
	}
}
