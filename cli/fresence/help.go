//go:build linux

package main

import (
	"fmt"
	"slices"
	"strings"

	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/x/ansi"
)

const (
	helpColumn = 33
	helpGap    = 4
	helpWidth  = 78
	narrowHelp = 40
)

type verb struct {
	name, operands, what string
	notes                []string
	flags                []option
}

type option struct{ name, operand, what string }

var readFlags = []option{
	{"--json", "", "JSON in a terminal too; a pipe always gets JSON"},
	{"--scenes", "", "add what custom tiles draw to the JSON"},
	{"--pictures", "", "add a PNG of each tile to the JSON"},
}

var setFlags = []option{
	{"--ttl", "2h", "how long the value lives, 24h by default, 0 until cleared"},
	{"--json", "<value>", "a value with a bar, a second line or a time"},
	{"--view", "<view>", "days, slots, agent, level, bars or plain"},
	{"--color", "<color>", "primary, secondary or tertiary"},
	{"--of", "3/20", "taken slots and all of them"},
	{"--mood", "<mood>", "working, waiting or done, for an agent"},
}

var verbs = []verb{
	{name: "get", what: "show everyone now", flags: readFlags},
	{name: "watch", what: "keep showing, live", flags: readFlags, notes: []string{"Arrows, PgUp and PgDn scroll, q quits."}},
	{
		name: "set", operands: "<name> <text>", what: "put a value on your card", flags: setFlags,
		notes: []string{"Without arguments it lists the values you have set."},
	},
	{name: "clear", operands: "<name>", what: "remove a value"},
	{
		name: "act", operands: "<room> <tile> <act> [value]", what: "tap a tile of your own card",
		notes: []string{
			"Without an act it lists what can be tapped. Rooms and tiles go by id or by name,",
			"and the room can be left out when only one room has the tile.",
			`A value that reads as a number is sent as one, '"5"' sends the text 5.`,
		},
	},
	{name: "version", what: "version of this command and of the app"},
	{name: "doctor", what: "what the app saw and how it named it"},
	{name: "help", operands: "[command]", what: "this text, or more about one command"},
}

var verbGroups = []struct {
	title string
	names []string
}{
	{"Look", []string{"get", "watch"}},
	{"Your card", []string{"set", "clear", "act"}},
	{"Fresence", []string{"doctor", "version", "help"}},
}

func findVerb(name string) *verb {
	if i := slices.IndexFunc(verbs, func(v verb) bool { return v.name == name }); i >= 0 {
		return &verbs[i]
	}
	return nil
}

func (v verb) usage() string { return strings.TrimSpace("fresence " + v.name + " " + v.operands) }

func helpTopic(args []string) (topic string, asked bool) {
	if len(args) == 0 {
		return "", true
	}
	name, rest := args[0], args[1:]
	switch {
	case name == "help" && len(rest) > 0:
		return rest[0], true
	case name == "help", name == "-h", name == "--help":
		return "", true
	case findVerb(name) == nil, len(rest) == 0:
		return "", false
	case rest[0] == "-h", rest[0] == "--help":
		return name, true
	case name == "act":
		return "", false
	}
	if end := slices.Index(rest, "--"); end >= 0 {
		rest = rest[:end]
	}
	return name, slices.Contains(rest, "--help")
}

func helpText(topic string) (string, error) {
	if topic == "" {
		return overview(), nil
	}
	v := findVerb(topic)
	if v == nil {
		return "", fmt.Errorf("unknown command %q", topic)
	}
	lines := append([]string{v.usage() + "  " + v.what}, v.notes...)
	if len(v.flags) > 0 {
		lines = append(lines, "", "Options")
		lines = append(lines, flagLines(v.flags)...)
	}
	return strings.Join(lines, "\n") + "\n", nil
}

func overview() string {
	lines := []string{"fresence  your card and your friends', from the terminal", "", "Commands"}
	for _, v := range verbs {
		lines = append(lines, helpLine(v.name, v.operands, v.what))
	}
	lines = append(lines, "", "Options of set")
	lines = append(lines, flagLines(setFlags)...)
	lines = append(lines, "", "Options of get and watch")
	lines = append(lines, flagLines(readFlags)...)
	return strings.Join(append(lines,
		"",
		"Examples",
		"  fresence set build passed --ttl 2h",
		`  fresence set disk --json '{"text":"71%","fill":0.71}'`,
		"  fresence get | jq -r '.rooms[].people[].name'",
		"",
	), "\n")
}

func flagLines(flags []option) []string {
	lines := make([]string, 0, len(flags))
	for _, f := range flags {
		lines = append(lines, helpLine(f.name, f.operand, f.what))
	}
	return lines
}

func helpLine(name, operand, what string) string {
	return fmt.Sprintf("  %-*s  %s", helpColumn-2, strings.TrimSpace(name+" "+operand), what)
}

type helpPanel struct {
	title string
	notes []string
	lines []option
}

func helpPanels(topic string) []helpPanel {
	v := findVerb(topic)
	if v == nil {
		var panels []helpPanel
		for _, group := range verbGroups {
			panel := helpPanel{title: group.title}
			for _, name := range group.names {
				listed := findVerb(name)
				panel.lines = append(panel.lines, option{listed.name, listed.operands, listed.what})
			}
			panels = append(panels, panel)
		}
		return panels
	}
	panels := []helpPanel{{title: v.usage(), notes: append([]string{sentence(v.what)}, v.notes...)}}
	if len(v.flags) > 0 {
		panels = append(panels, helpPanel{title: "Options", lines: v.flags})
	}
	return panels
}

func helpScreen(topic string, screen *terminal) string {
	colors := screen.colors()
	width, _ := screen.size()
	width = min(width, helpWidth)
	inner, main, quiet := width, lipgloss.NewStyle(), colors.quiet()
	framed := screen.blocks && width >= narrowHelp
	if framed {
		inner = width - 2*panelPadding
		main = main.Background(colors.panel).Foreground(colors.text)
		quiet = quiet.Background(colors.panel)
	}
	var out strings.Builder
	panels := helpPanels(topic)
	column := columnOf(panels)
	for i, panel := range panels {
		if i > 0 && !framed {
			out.WriteString("\n")
		}
		lines := []string{main.Bold(true).Foreground(colors.accent).Render(cut(panel.title, inner))}
		for _, note := range panel.notes {
			for _, part := range strings.Split(ansi.Wrap(note, inner, ""), "\n") {
				lines = append(lines, quiet.Render(part))
			}
		}
		for _, entry := range panel.lines {
			lines = append(lines, helpEntry(entry, inner, column, main, quiet)...)
		}
		if framed {
			lines = framedLines(lines, width, colors)
		}
		out.WriteString(strings.Join(lines, "\n") + "\n")
	}
	return out.String()
}

func columnOf(panels []helpPanel) int {
	widest := 0
	for _, panel := range panels {
		for _, entry := range panel.lines {
			widest = max(widest, lipgloss.Width(strings.TrimSpace(entry.name+" "+entry.operand)))
		}
	}
	return min(widest+helpGap, helpColumn)
}

func helpEntry(entry option, width, column int, main, quiet lipgloss.Style) []string {
	left := main.Bold(true).Render(entry.name)
	if entry.operand != "" {
		left += quiet.Render(" " + entry.operand)
	}
	room := width - column
	if room < narrowHelp/2 {
		return []string{cut(left, width), quiet.Render(cut("  "+entry.what, width))}
	}
	var lines []string
	for i, part := range strings.Split(ansi.Wrap(entry.what, room, ""), "\n") {
		if i > 0 {
			left = ""
		}
		lines = append(lines, pad(left, column, main)+quiet.Render(part))
	}
	return lines
}
