//go:build linux

package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"strings"

	"charm.land/lipgloss/v2"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

var doctorNamedBy = map[protocol.ApiDoctorItemNamedBy]string{
	protocol.ApiDoctorItemNamedByCatalog:      "from the app catalog",
	protocol.ApiDoctorItemNamedByLocalFile:    "from your apps.json",
	protocol.ApiDoctorItemNamedByDesktopEntry: "from its desktop entry, not in the catalog",
	protocol.ApiDoctorItemNamedByPrefix:       "guessed from the start of its class",
	protocol.ApiDoctorItemNamedByShortened:    "shortened from its class, no catalog or desktop entry matches",
	protocol.ApiDoctorItemNamedByLauncher:     "from the game launcher",
}

// The report is pasted into issues, so a pipe and a terminal get the same text.
func printDoctor(out output, ok json.RawMessage) error {
	var result protocol.ApiResult
	if err := decode(ok, &result); err != nil {
		return err
	}
	if result.Doctor == nil || result.Version == nil {
		return &unreadableError{cause: errors.New("no doctor report")}
	}
	heading := lipgloss.NewStyle()
	if out.term != nil {
		heading = strong
	}
	report := result.Doctor
	system := report.Os
	if report.Desktop != nil {
		system += ", " + *report.Desktop
	}
	lines := []string{
		heading.Render(printableText("fresence " + *result.Version + " on " + system)),
		printableText(doctorLocalApps(report.LocalApps)),
	}
	entries := false
	for _, section := range []struct {
		title  string
		source protocol.ApiDoctorSource
	}{{"Windows", report.Windows}, {"Players", report.Players}, {"Games", report.Games}} {
		title := section.title
		if section.source.Source != nil {
			title += " (" + *section.source.Source + ")"
		}
		lines = append(lines, "", heading.Render(printableText(title)))
		for _, line := range doctorSourceLines(section.source) {
			lines = append(lines, "  "+printableText(line))
		}
		for _, item := range section.source.Items {
			entries = entries || item.Entry != nil
		}
	}
	if entries {
		lines = append(lines, "", "To try an entry, add it to the list in apps.json in the Fresence config folder and restart the app.")
	}
	_, err := fmt.Fprintln(out, strings.Join(lines, "\n"))
	return err
}

func doctorLocalApps(local protocol.ApiDoctorLocalApps) string {
	switch local.State {
	case protocol.ApiDoctorLocalAppsStateAbsent:
		return "apps.json: none"
	case protocol.ApiDoctorLocalAppsStateRead:
		return "apps.json: read"
	case protocol.ApiDoctorLocalAppsStateIgnored:
		if local.Reason != nil {
			return "apps.json: ignored, " + *local.Reason
		}
	}
	return "apps.json: " + string(local.State)
}

func doctorSourceLines(source protocol.ApiDoctorSource) []string {
	var lines []string
	switch source.State {
	case protocol.ApiDoctorSourceStateUnsupported:
		return []string{"not supported on this system"}
	case protocol.ApiDoctorSourceStateFailing:
		lines = append(lines, "the last read failed")
	case protocol.ApiDoctorSourceStateAnswers:
	}
	switch {
	case source.Items == nil:
		return append(lines, "not read yet")
	case len(source.Items) == 0:
		return append(lines, "nothing seen since the app started")
	}
	for _, item := range source.Items {
		lines = append(lines, doctorItemLine(item))
		if item.Entry != nil {
			lines = append(lines, "  "+*item.Entry)
		}
	}
	return lines
}

func doctorItemLine(item protocol.ApiDoctorItem) string {
	ids := strings.Join(item.Ids, ", ")
	if len(item.Ids) == 0 {
		ids = "one-site browser window (id withheld, it holds the address)"
	}
	var match []string
	if item.Name != nil {
		match = append(match, *item.Name)
	}
	if item.NamedBy != nil {
		match = append(match, doctorNamedBy[*item.NamedBy])
	}
	if len(match) == 0 {
		match = []string{"no entry matches"}
	}
	return ids + ": " + strings.Join(match, ", ")
}
