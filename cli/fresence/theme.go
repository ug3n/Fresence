//go:build linux

package main

import (
	"image/color"
	"slices"
	"time"

	"charm.land/lipgloss/v2"
)

//go:generate go test -count=1 -run ^TestInstallerSharesTheTheme$ . -update

type palette struct {
	text, muted, panel, raised color.Color
	accent, good, held, bad    color.Color
	people, tiles              []color.Color
}

type theme struct {
	dark, light palette
	logo        []color.Color
}

var (
	ink      = lipgloss.Color("#17141C")
	snow     = lipgloss.Color("#ECE6F0")
	gameTone = lipgloss.Color("#2A2350")
	skyTone  = lipgloss.Color("#774C5E")

	everyday = theme{
		dark: onDark("#FFB020", "#F2C46D",
			"#B69CFF", "#FF8FB8", "#6FD3E8", "#F2C46D", "#8EDB9B", "#FFA27A"),
		light: onLight("#8F5B00", "#8F5B00",
			"#6A45D9", "#C22E6B", "#0B7285", "#8F5B00", "#2B7A3D", "#B5431A"),
		logo: hexColors("#7A5310", "#C4861B", "#FFB020"),
	}.tiled("#CBBFF0", "#575072", "#F7C5E8")
	newYear = theme{
		dark: onDark("#FF6B70", "#A8DDF5",
			"#FF6B70", "#7ADBA5", "#A8DDF5", "#F3B9C3"),
		light: onLight("#B3202C", "#0B6A8A",
			"#B3202C", "#157347", "#0B6A8A", "#8A3A52"),
		logo: hexColors("#2F6B45", "#4E9A63", "#FF6B70"),
	}.tiled("#CFE6F2", "#2D6742", "#F4C2C7")
	// Keep in agreement with NEW_YEAR in Season.kt.
	newYearMonths = []time.Month{time.December, time.January}
)

func onDark(accent, held string, people ...string) palette {
	return palette{
		text: snow, muted: lipgloss.Color("#A9A3B5"), panel: lipgloss.Color("#211D25"), raised: lipgloss.Color("#322E3A"),
		accent: lipgloss.Color(accent), good: lipgloss.Color("#7ADBA5"), held: lipgloss.Color(held), bad: lipgloss.Color("#FF7A8A"),
		people: hexColors(people...),
	}
}

func onLight(accent, held string, people ...string) palette {
	return palette{
		text: lipgloss.Color("#1D1A22"), muted: lipgloss.Color("#5F5969"), panel: lipgloss.Color("#F0ECF6"), raised: lipgloss.Color("#DDD6E8"),
		accent: lipgloss.Color(accent), good: lipgloss.Color("#157347"), held: lipgloss.Color(held), bad: lipgloss.Color("#B3202C"),
		people: hexColors(people...),
	}
}

func (p palette) quiet() lipgloss.Style { return lipgloss.NewStyle().Foreground(p.muted) }

func (t theme) tiled(tones ...string) theme {
	t.dark.tiles, t.light.tiles = hexColors(tones...), hexColors(tones...)
	return t
}

func hexColors(values ...string) []color.Color {
	colors := make([]color.Color, 0, len(values))
	for _, value := range values {
		colors = append(colors, lipgloss.Color(value))
	}
	return colors
}

func paletteFor(dark bool, now time.Time) palette {
	current := everyday
	if slices.Contains(newYearMonths, now.Month()) {
		current = newYear
	}
	if dark {
		return current.dark
	}
	return current.light
}
