//go:build linux

package main

import (
	"encoding/json"
	"fmt"
	"hash/fnv"
	"image/color"
	"strings"
	"time"
	"unicode"

	"charm.land/lipgloss/v2"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	maxLabelWidth = 16
	trackWidth    = 24
)

type row struct {
	label, text, detail string
	fill                *float64
	track               *track
	stale, media        bool
}

type track struct{ position, length time.Duration }

func decodePrintable(ok json.RawMessage) (result protocol.ApiResult, err error) {
	var loose any
	if err := decode(ok, &loose); err != nil {
		return result, err
	}
	safe, err := json.Marshal(printable(loose))
	if err != nil {
		return result, err
	}
	return result, decode(safe, &result)
}

// Friends write these strings, and a terminal executes the escape sequences it is sent.
func printable(value any) any {
	switch value := value.(type) {
	case string:
		return printableText(value)
	case []any:
		for i := range value {
			value[i] = printable(value[i])
		}
	case map[string]any:
		for name := range value {
			value[name] = printable(value[name])
		}
	}
	return value
}

func printableText(text string) string {
	return strings.Map(func(r rune) rune {
		switch {
		case unicode.IsSpace(r):
			return ' '
		case unicode.IsControl(r), unicode.Is(unicode.Bidi_Control, r):
			return -1
		}
		return r
	}, text)
}

const noRooms = "No rooms yet"

func roomLines(rooms []protocol.ApiRoom, width int, colors palette, now time.Time) []string {
	if len(rooms) == 0 {
		return []string{cut(colors.quiet().Render(noRooms), width)}
	}
	var lines []string
	for i, room := range rooms {
		if i > 0 {
			lines = append(lines, "")
		}
		lines = append(lines, roomTitle(room, width, colors))
		tones := personTones(room.People, len(colors.people))
		for j, person := range room.People {
			lines = append(lines, "")
			lines = append(lines, personLines(person, tones[j], width, colors, now)...)
		}
	}
	return lines
}

func roomTitle(room protocol.ApiRoom, width int, colors palette) string {
	online := 0
	for _, person := range room.People {
		if person.Online {
			online++
		}
	}
	name, count := fit(room.Name, fmt.Sprintf("  %d of %d online", online, len(room.People)), width)
	return strong.Foreground(colors.accent).Render(name) + colors.quiet().Render(count)
}

func personTones(people []protocol.ApiPerson, tones int) []int {
	picked := make([]int, len(people))
	for i, person := range people {
		picked[i] = toneOf(person.ID, tones)
		if i > 0 && picked[i] == picked[i-1] {
			picked[i] = (picked[i] + 1) % tones
		}
	}
	return picked
}

func toneOf(id string, tones int) int {
	hash := fnv.New32a()
	hash.Write([]byte(id))
	return int(hash.Sum32()) % tones
}

func personLines(person protocol.ApiPerson, tone, width int, colors palette, now time.Time) []string {
	from, to := colors.people[tone], colors.people[(tone+1)%len(colors.people)]
	if !person.Online {
		from, to = colors.muted, colors.muted
	}
	nameTone := from
	if isSet(person.Sealed) {
		nameTone = colors.muted
	}
	note := statusText(person)
	if note != "" {
		note = "  " + note
	}
	name, note := fit(person.Name, note, width)
	lines := []string{strong.Foreground(nameTone).Render(name) + colors.quiet().Render(note)}

	var rows []row
	for _, tile := range person.Tiles {
		rows = append(rows, tileRows(tile, now)...)
	}
	edge := lipgloss.NewStyle().Foreground(from).Render("▎") + " "
	return append(lines, rowLines(rows, edge, maxLabelWidth, width, from, to, colors)...)
}

func rowLines(rows []row, edge string, maxLabel, width int, from, to color.Color, colors palette) []string {
	labelWidth := 0
	for _, entry := range rows {
		labelWidth = max(labelWidth, min(lipgloss.Width(entry.label), maxLabel))
	}
	room := width - lipgloss.Width(edge) - labelWidth - 2
	lines := make([]string, 0, len(rows))
	for _, entry := range rows {
		lines = append(lines, cut(edge+colors.quiet().Render(pad(entry.label, labelWidth, lipgloss.NewStyle()))+"  "+entry.body(room, from, to, colors), width))
		if entry.track == nil {
			continue
		}
		if played := entry.track.line(room, from, to, colors); played != "" {
			lines = append(lines, edge+strings.Repeat(" ", labelWidth+2)+played)
		}
	}
	return lines
}

func statusText(person protocol.ApiPerson) string {
	var parts []string
	if isSet(person.Me) {
		parts = append(parts, "you")
	}
	switch {
	case isSet(person.Sealed):
		parts = append(parts, "closed")
	case !person.Online:
		parts = append(parts, "offline")
	}
	if person.Note != nil && *person.Note != "" {
		parts = append(parts, `"`+*person.Note+`"`)
	}
	return strings.Join(parts, " · ")
}

func (r row) body(width int, from, to color.Color, colors palette) string {
	bar, detail := "", ""
	if r.fill != nil && width >= barWidth+2+lipgloss.Width(r.text) {
		bar = gradientBar(*r.fill, barWidth, from, to, "█", "░") + "  "
	}
	if r.detail != "" {
		detail = " · " + r.detail
	}
	text, detail := fit(r.text, detail, width-lipgloss.Width(bar))
	if r.stale {
		text = colors.quiet().Render(text)
	}
	return bar + text + colors.quiet().Render(detail)
}

func (t track) line(width int, from, to color.Color, colors palette) string {
	played := "  " + clockTime(t.position) + " / " + clockTime(t.length)
	length := min(trackWidth, width-lipgloss.Width(played))
	if length < 1 {
		return ""
	}
	fill := float64(t.position) / float64(t.length)
	return gradientBar(fill, length, from, to, "━", "─") + colors.quiet().Render(played)
}

func tileRows(tile protocol.ApiTile, now time.Time) []row {
	one := func(label, text, detail string) []row {
		if tile.Label != nil {
			label = *tile.Label
		}
		return []row{{label: label, text: text, detail: detail, stale: isSet(tile.Stale)}}
	}
	switch tile.Type {
	case "value":
		return valueRows("", valueOf(tile), now)
	case "battery", "computer":
		var rows []row
		for _, item := range tile.Items {
			rows = append(rows, valueRows(deviceLabel(tile.Type, item), item, now)...)
		}
		return rows
	case "media":
		if str(tile.Title) == "" && str(tile.Artist) == "" {
			return one(orElse(tile.Kind, "media"), "nothing playing", "")
		}
		rows := one(orElse(tile.Kind, "media"), str(tile.Title), str(tile.Artist))
		if tile.Playing != nil && !*tile.Playing {
			rows[0].detail = joined(rows[0].detail, "paused")
		}
		rows[0].track, rows[0].media = trackOf(tile, now), true
		return rows
	case "game":
		detail := ""
		if tile.Since != nil {
			detail = span(now.Sub(*tile.Since))
		}
		return one("game", str(tile.Name), detail)
	case "weather":
		text := str(tile.Place)
		if tile.TempC != nil {
			text = strings.TrimSpace(fmt.Sprintf("%s  %.0f°", text, *tile.TempC))
		}
		return one("weather", text, strings.ReplaceAll(str(tile.Condition), "_", " "))
	case "air":
		if tile.UsAqi == nil {
			return nil
		}
		return one("air", fmt.Sprintf("AQI %d", *tile.UsAqi), "")
	case "flight":
		return one("flight", str(tile.Callsign), strings.ReplaceAll(str(tile.Phase), "_", " "))
	case "chess":
		text := str(tile.User)
		if tile.Rating != nil {
			text = strings.TrimSpace(fmt.Sprintf("%s  %d", text, *tile.Rating))
		}
		return one("chess", text, str(tile.Mode))
	case "clock":
		if tile.UtcOffsetS == nil {
			return nil
		}
		return one("clock", now.In(time.FixedZone("", *tile.UtcOffsetS)).Format("15:04"), "")
	case "text":
		return one("note", str(tile.Text), "")
	case "photos", "clips":
		if len(tile.Items) == 0 {
			return nil
		}
		return one(tile.Type, fmt.Sprint(len(tile.Items)), timeLeft(tile.Items, now))
	case "scene":
		return []row{sceneRow(tile, now)}
	}
	return nil
}

func valueOf(tile protocol.ApiTile) protocol.ApiItem {
	return protocol.ApiItem{
		Label: tile.Label, Source: tile.Source, Stale: tile.Stale, Text: tile.Text, Subtext: tile.Subtext, Fill: tile.Fill,
		UsedBytes: tile.UsedBytes, TotalBytes: tile.TotalBytes, Time: tile.Time, Since: tile.Since,
		Charging: tile.Charging, Count: tile.Count, Goal: tile.Goal, DurationS: tile.DurationS,
	}
}

func deviceLabel(kind string, item protocol.ApiItem) string {
	device := str(item.Device)
	if kind == "battery" {
		return device
	}
	return strings.TrimSpace(device + " " + sourceName(item.Source))
}

func sourceName(source *string) string {
	name := str(source)
	for _, prefix := range []string{"set_", "cmd_"} {
		name = strings.TrimPrefix(name, prefix)
	}
	return name
}

func valueRows(label string, item protocol.ApiItem, now time.Time) []row {
	if item.Label != nil {
		label = *item.Label
	}
	if label == "" {
		label = sourceName(item.Source)
	}
	r := row{label: label, fill: item.Fill, detail: str(item.Subtext), stale: isSet(item.Stale)}
	switch {
	case item.Text != nil:
		r.text = *item.Text
	case item.Count != nil:
		r.text = fmt.Sprint(*item.Count)
		if item.Goal != nil && *item.Goal > 0 {
			r.text += fmt.Sprintf(" of %d", *item.Goal)
			reached := float64(*item.Count) / float64(*item.Goal)
			r.fill = &reached
		}
	case item.DurationS != nil:
		r.text = span(time.Duration(*item.DurationS) * time.Second)
	case item.Time != nil:
		r.text, r.fill = countdown(*item.Time, item.Since, now)
	case item.Since != nil:
		r.text = span(now.Sub(*item.Since))
	case item.UsedBytes != nil && item.TotalBytes != nil:
		r.text = byteSize(*item.UsedBytes) + " of " + byteSize(*item.TotalBytes)
	case item.Fill != nil:
		r.text = fmt.Sprintf("%.0f%%", *item.Fill*100)
	default:
		return nil
	}
	if isSet(item.Charging) {
		r.detail = joined(r.detail, "charging")
	}
	return []row{r}
}

func countdown(target time.Time, since *time.Time, now time.Time) (string, *float64) {
	left := target.Sub(now)
	if left <= 0 {
		return span(-left) + " ago", nil
	}
	if since == nil || !since.Before(target) {
		return "in " + span(left), nil
	}
	passed := float64(now.Sub(*since)) / float64(target.Sub(*since))
	return "in " + span(left), &passed
}

func trackOf(tile protocol.ApiTile, now time.Time) *track {
	if tile.LengthS == nil || tile.PositionS == nil || *tile.LengthS < 1 {
		return nil
	}
	length := seconds(*tile.LengthS)
	position := seconds(*tile.PositionS)
	if isSet(tile.Playing) && tile.PositionAt != nil {
		position += now.Sub(*tile.PositionAt)
	}
	return &track{position: min(max(position, 0), length), length: length}
}

func timeLeft(posts []protocol.ApiItem, now time.Time) string {
	var last time.Time
	for _, post := range posts {
		if post.ExpiresAt != nil && post.ExpiresAt.After(last) {
			last = *post.ExpiresAt
		}
	}
	if !last.After(now) {
		return ""
	}
	return span(last.Sub(now)) + " left"
}

func seconds(value float64) time.Duration { return time.Duration(value * float64(time.Second)) }

func span(d time.Duration) string {
	minutes := int(d / time.Minute)
	days, hours := minutes/(24*60), minutes/60%24
	switch {
	case minutes < 1:
		return "under 1 min"
	case days > 0 && hours > 0:
		return fmt.Sprintf("%d d %d h", days, hours)
	case days > 0:
		return fmt.Sprintf("%d d", days)
	case hours > 0 && minutes%60 > 0:
		return fmt.Sprintf("%d h %d min", hours, minutes%60)
	case hours > 0:
		return fmt.Sprintf("%d h", hours)
	}
	return fmt.Sprintf("%d min", minutes)
}

func clockTime(d time.Duration) string {
	total := int(d / time.Second)
	if total >= 3600 {
		return fmt.Sprintf("%d:%02d:%02d", total/3600, total/60%60, total%60)
	}
	return fmt.Sprintf("%d:%02d", total/60, total%60)
}

func byteSize(bytes int) string {
	size, unit := float64(bytes), 0
	units := []string{"B", "KB", "MB", "GB", "TB", "PB"}
	for size >= 1000 && unit < len(units)-1 {
		size /= 1000
		unit++
	}
	if size < 10 && unit > 0 {
		return fmt.Sprintf("%.1f %s", size, units[unit])
	}
	return fmt.Sprintf("%.0f %s", size, units[unit])
}

func joined(left, right string) string {
	if left == "" {
		return right
	}
	return left + " · " + right
}

func str(value *string) string { return orElse(value, "") }

func orElse(value *string, fallback string) string {
	if value == nil {
		return fallback
	}
	return *value
}

func isSet(value *bool) bool { return value != nil && *value }
