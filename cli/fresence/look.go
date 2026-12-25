//go:build linux

package main

import (
	"image/color"
	"io"
	"os"
	"strings"
	"time"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/colorprofile"
	"github.com/charmbracelet/x/ansi"
	"github.com/charmbracelet/x/term"
	"golang.org/x/sys/unix"
)

const (
	fallbackWidth  = 80
	fallbackHeight = 24
	barWidth       = 10
)

type output struct {
	io.Writer
	term *terminal
}

type terminal struct {
	size     func() (width, height int)
	dark     func() bool
	now      func() time.Time
	pictures func() tea.ImageSupportMsg
	program  []tea.ProgramOption
	blocks   bool
}

func (t *terminal) colors() palette { return paletteFor(t.dark(), t.now()) }

func openOutput(file *os.File) output {
	if !term.IsTerminal(file.Fd()) || os.Getenv("TERM") == "dumb" {
		return output{Writer: file}
	}
	asks := term.IsTerminal(os.Stdin.Fd()) && ownsTerminal(file)
	program := []tea.ProgramOption{tea.WithOutput(file), tea.WithInput(nil)}
	if asks {
		program[1] = tea.WithInput(os.Stdin)
	}
	return output{
		Writer: colorprofile.NewWriter(file, os.Environ()),
		term: &terminal{
			size: func() (int, int) {
				width, height, err := term.GetSize(file.Fd())
				if err != nil || width <= 0 || height <= 0 {
					return fallbackWidth, fallbackHeight
				}
				return width, height
			},
			dark: func() bool { return !ownsTerminal(file) || lipgloss.HasDarkBackground(os.Stdin, file) },
			now:  time.Now,
			pictures: func() tea.ImageSupportMsg {
				if !asks {
					return tea.ImageSupportMsg{Protocol: tea.ImageProtocolHalfBlocks}
				}
				return askPictureSupport(program)
			},
			program: program,
			blocks:  colorprofile.Detect(file, os.Environ()) >= colorprofile.ANSI256,
		},
	}
}

// Asking for the background changes the terminal mode, and the kernel stops a background job that does it.
func ownsTerminal(file *os.File) bool {
	group, err := unix.IoctlGetInt(int(file.Fd()), unix.TIOCGPGRP)
	return err == nil && group == unix.Getpgrp()
}

var (
	strong = lipgloss.NewStyle().Bold(true)
	faint  = lipgloss.NewStyle().Faint(true)
)

func gradientBar(fill float64, width int, from, to color.Color, full, empty string) string {
	filled := int(min(max(fill, 0), 1)*float64(width) + 0.5)
	var bar strings.Builder
	for _, tone := range lipgloss.Blend1D(width, from, to)[:filled] {
		bar.WriteString(lipgloss.NewStyle().Foreground(tone).Render(full))
	}
	if filled < width {
		bar.WriteString(faint.Render(strings.Repeat(empty, width-filled)))
	}
	return bar.String()
}

const panelPadding = 3

func framedLines(lines []string, width int, colors palette) []string {
	face := lipgloss.NewStyle().Background(colors.panel)
	side := face.Render(strings.Repeat(" ", panelPadding))
	framed := []string{panelEdge("▄", width, colors.panel)}
	for _, line := range lines {
		framed = append(framed, side+pad(line, width-2*panelPadding, face)+side)
	}
	return append(framed, panelEdge("▀", width, colors.panel))
}

func cut(text string, width int) string {
	return ansi.Truncate(text, max(width, 1), "…")
}

func fit(text, detail string, width int) (string, string) {
	if detail == "" {
		return cut(text, width), ""
	}
	detail = cut(detail, max(width*2/3, width-lipgloss.Width(text)))
	room := width - lipgloss.Width(detail)
	if room < 1 {
		return cut(text, width), ""
	}
	return cut(text, room), detail
}

func pad(text string, width int, space lipgloss.Style) string {
	text = cut(text, width)
	return text + space.Render(strings.Repeat(" ", max(0, width-lipgloss.Width(text))))
}
