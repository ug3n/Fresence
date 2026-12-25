//go:build linux

package main

import (
	"flag"
	"fmt"
	"image/color"
	"math"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"
)

var update = flag.Bool("update", false, "write the theme block of install.sh")

const (
	installer  = "../../packaging/install.sh"
	blockStart = "# Written by go generate ./cli/fresence from theme.go.\n"
	blockEnd   = "# End of the generated theme.\n"
)

func TestInstallerSharesTheTheme(t *testing.T) {
	raw, err := os.ReadFile(installer)
	if err != nil {
		t.Fatal(err)
	}
	head, rest, found := strings.Cut(string(raw), blockStart)
	block, tail, ended := strings.Cut(rest, blockEnd)
	if !found || !ended {
		t.Fatal("install.sh has no theme block")
	}
	want := installerTheme()
	if block == want {
		return
	}
	if !*update {
		t.Fatalf("install.sh has another theme, run go generate ./cli/fresence\ngot:\n%s\nwant:\n%s", block, want)
	}
	if err := os.WriteFile(installer, []byte(head+blockStart+want+blockEnd+tail), 0o755); err != nil {
		t.Fatal(err)
	}
}

func installerTheme() string {
	months := make([]string, 0, len(newYearMonths))
	for _, month := range newYearMonths {
		months = append(months, fmt.Sprintf("%02d", month))
	}
	return fmt.Sprintf("INK=%q\n", triple(ink)) +
		"case \"$(date +%m)\" in\n" +
		"    " + strings.Join(months, " | ") + ")\n        NEW_YEAR=true\n" + shellTheme(newYear) + "        ;;\n" +
		"    *)\n        NEW_YEAR=false\n" + shellTheme(everyday) + "        ;;\n" +
		"esac\n"
}

// Keep the order in agreement with TONES in install.sh.
func shellTheme(tones theme) string {
	return shellTones("DARK", tones.dark, tones.dark.text) +
		shellTones("LIGHT", tones.light, tones.light.held) +
		fmt.Sprintf("        RINGS=(%s)\n", triples(tones.logo...))
}

func shellTones(name string, side palette, flake color.Color) string {
	return fmt.Sprintf("        %s=(%s)\n", name, triples(side.text, side.muted, side.raised, side.accent, side.good, side.bad, flake))
}

func triples(tones ...color.Color) string {
	quoted := make([]string, 0, len(tones))
	for _, tone := range tones {
		quoted = append(quoted, strconv.Quote(triple(tone)))
	}
	return strings.Join(quoted, " ")
}

func triple(tone color.Color) string {
	r, g, b, _ := tone.RGBA()
	return fmt.Sprintf("%d;%d;%d", r>>8, g>>8, b>>8)
}

func TestNewYearIsAllOfDecemberAndJanuary(t *testing.T) {
	for day, want := range map[string]palette{
		"2026-11-30": everyday.dark,
		"2026-12-01": newYear.dark,
		"2027-01-31": newYear.dark,
		"2027-02-01": everyday.dark,
	} {
		now, err := time.Parse(time.DateOnly, day)
		if err != nil {
			t.Fatal(err)
		}
		if got := paletteFor(true, now); got.accent != want.accent {
			t.Errorf("%s: accent %v, want %v", day, got.accent, want.accent)
		}
	}
}

func TestTileTextsAreReadable(t *testing.T) {
	t.Parallel()
	for name, side := range map[string]palette{
		"everyday dark": everyday.dark, "everyday light": everyday.light, "new year dark": newYear.dark, "new year light": newYear.light,
	} {
		for _, tone := range append([]color.Color{gameTone, skyTone, side.raised}, side.tiles...) {
			words, quiet := side.inksOn(tone)
			for _, ink := range []color.Color{words, quiet} {
				if got := contrast(ink, tone); got < 4.5 {
					t.Errorf("%s: %.2f for %s on %s", name, got, triple(ink), triple(tone))
				}
			}
		}
	}
}

func contrast(a, b color.Color) float64 {
	light, dark := luminance(a), luminance(b)
	return (max(light, dark) + 0.05) / (min(light, dark) + 0.05)
}

func luminance(tone color.Color) float64 {
	linear := func(v uint32) float64 {
		c := float64(v) / 0xffff
		if c <= 0.04045 {
			return c / 12.92
		}
		return math.Pow((c+0.055)/1.055, 2.4)
	}
	r, g, b, _ := tone.RGBA()
	return 0.2126*linear(r) + 0.7152*linear(g) + 0.0722*linear(b)
}
