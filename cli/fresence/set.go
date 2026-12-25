//go:build linux

package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strconv"
	"strings"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	defaultTTL   = 24 * time.Hour
	maxNameWidth = 32
	offCardHint  = "Add it in the card editor, under From scripts"
	maxSlots     = 1000
)

// Like protocol.ApiSet, but the value goes to the app as typed: it is the app that refuses an unknown field.
type setRequest struct {
	Set setBody `json:"set"`
}

type setBody struct {
	Name       string          `json:"name"`
	Value      json.RawMessage `json:"value"`
	TTLSeconds int64           `json:"ttl_s"`
}

func parseSet(args []string) (command, error) {
	if len(args) == 0 {
		return ask(protocol.ApiRequest{Values: &protocol.ApiEmpty{}}, printValues), nil
	}
	positional, given, err := splitFlags(args, setFlags)
	if err != nil {
		return nil, err
	}
	ttl, err := lifetime(given)
	if err != nil {
		return nil, err
	}
	raw, err := setValue(positional, given)
	if err != nil {
		return nil, err
	}
	name := positional[0]
	return ask(
		setRequest{Set: setBody{Name: name, Value: raw, TTLSeconds: int64(ttl / time.Second)}},
		func(out output, ok json.RawMessage) error { return printSet(out, name, raw, ttl, ok) },
	), nil
}

func setValue(positional []string, given map[string]string) (json.RawMessage, error) {
	if text, ok := given["--json"]; ok {
		for _, flag := range []string{"--view", "--color", "--of", "--mood"} {
			if _, both := given[flag]; both {
				return nil, fmt.Errorf("%s does not go with --json, write it as a field of the value", flag)
			}
		}
		if len(positional) != 1 {
			return nil, errors.New("set takes a name and either one text or --json")
		}
		return compactJSON(text)
	}
	var value protocol.ApiValue
	_, counted := given["--of"]
	_, moody := given["--mood"]
	switch {
	case len(positional) == 2:
		value.Text = &positional[1]
	case len(positional) != 1 || !counted && !moody:
		return nil, errors.New("set takes a name and either one text or --json")
	}
	var err error
	if value.View, err = choice(given, "--view", protocol.ApiValueViewDays, protocol.ApiValueViewSlots,
		protocol.ApiValueViewAgent, protocol.ApiValueViewLevel, protocol.ApiValueViewBars, protocol.ApiValueViewPlain); err != nil {
		return nil, err
	}
	if value.Color, err = choice(given, "--color", protocol.ApiValueColorPrimary, protocol.ApiValueColorSecondary,
		protocol.ApiValueColorTertiary); err != nil {
		return nil, err
	}
	if value.Mood, err = choice(given, "--mood", protocol.ApiValueMoodWorking, protocol.ApiValueMoodWaiting,
		protocol.ApiValueMoodDone); err != nil {
		return nil, err
	}
	if value.Count, value.Max, err = slotCount(given); err != nil {
		return nil, err
	}
	return json.Marshal(value)
}

func choice[T ~string](given map[string]string, flag string, allowed ...T) (*T, error) {
	text, ok := given[flag]
	if !ok {
		return nil, nil
	}
	if value := T(text); slices.Contains(allowed, value) {
		return &value, nil
	}
	names := make([]string, len(allowed))
	for i, name := range allowed {
		names[i] = string(name)
	}
	return nil, fmt.Errorf("%s %q is not one of %s", flag, text, strings.Join(names, ", "))
}

func slotCount(given map[string]string) (count, limit *int, err error) {
	text, ok := given["--of"]
	if !ok {
		return nil, nil, nil
	}
	left, right, _ := strings.Cut(text, "/")
	taken, takenErr := strconv.Atoi(left)
	all, allErr := strconv.Atoi(right)
	if takenErr != nil || allErr != nil || all < 1 || all > maxSlots || taken < 0 || taken > all {
		return nil, nil, fmt.Errorf("--of %q is not taken/all such as 3/20, all from 1 to %d", text, maxSlots)
	}
	return &taken, &all, nil
}

func lifetime(given map[string]string) (time.Duration, error) {
	text, ok := given["--ttl"]
	if !ok {
		return defaultTTL, nil
	}
	ttl, err := time.ParseDuration(text)
	if err != nil || ttl < 0 || ttl%time.Second != 0 {
		return 0, fmt.Errorf("--ttl %q is not 0 or a duration of whole seconds such as 90s, 2m or 24h", text)
	}
	return ttl, nil
}

func compactJSON(text string) (json.RawMessage, error) {
	var compact bytes.Buffer
	if err := json.Compact(&compact, []byte(text)); err != nil {
		return nil, fmt.Errorf("--json is not JSON: %w", err)
	}
	return compact.Bytes(), nil
}

func printSet(out output, name string, value json.RawMessage, ttl time.Duration, ok json.RawMessage) error {
	var result protocol.ApiResult
	if err := decode(ok, &result); err != nil {
		return err
	}
	var text string
	switch {
	case out.term != nil:
		var sent struct{ Text string }
		if err := json.Unmarshal(value, &sent); err != nil {
			return err
		}
		text = setReply(name, sent.Text, ttl, result, out.term.colors(), out.term.now())
	case result.OnCard != nil && !*result.OnCard:
		text = name + ": saved, not on your card yet\n"
	case isSet(result.Hidden):
		text = name + ": saved, hidden while you are incognito\n"
	}
	_, err := fmt.Fprint(out, text)
	return err
}

func setReply(name, text string, ttl time.Duration, result protocol.ApiResult, colors palette, now time.Time) string {
	body := strong.Render(name)
	if text != "" {
		body += "  " + printableText(text)
	}
	switch {
	case result.OnCard != nil && !*result.OnCard:
		return colors.reply(colors.held, "Saved", body, "not on your card yet", offCardHint)
	case isSet(result.Hidden):
		return colors.reply(colors.held, "Saved", body, "hidden while you are incognito", "")
	}
	lives := "until you clear it"
	if ttl > 0 {
		lives = until(now.Add(ttl), now)
	}
	return colors.reply(colors.good, "On your card", body, lives, "")
}

func until(end, now time.Time) string {
	end = end.In(now.Location())
	switch {
	case end.YearDay() == now.YearDay() && end.Year() == now.Year():
		return "until " + end.Format("15:04")
	case end.Sub(now) < 6*24*time.Hour:
		return "until " + end.Format("Mon 15:04")
	}
	return "until " + end.Format("2 Jan 2006")
}

func printValues(out output, ok json.RawMessage) error {
	if out.term == nil {
		return printJSON(out, ok)
	}
	result, err := decodePrintable(ok)
	if err != nil {
		return err
	}
	width, _ := out.term.size()
	now := out.term.now()
	_, err = fmt.Fprintln(out, strings.Join(valueLines(result.Values, width, out.term.colors(), now), "\n"))
	return err
}

func valueLines(values []protocol.ApiPushed, width int, colors palette, now time.Time) []string {
	if len(values) == 0 {
		return []string{cut(colors.quiet().Render("Nothing is set. Try ")+"fresence set build passed", width)}
	}
	rows := make([]row, 0, len(values))
	offCard := false
	for _, value := range values {
		r := row{label: value.Name, text: "set"}
		if drawn := valueRows(value.Name, itemOf(value.Value), now); len(drawn) > 0 {
			r = drawn[0]
		}
		r.detail = joined(r.detail, whereShown(value, now))
		rows = append(rows, r)
		offCard = offCard || !value.OnCard
	}
	lines := rowLines(rows, "", maxNameWidth, width, colors.accent, colors.accent, colors)
	if offCard {
		lines = append(lines, "", cut(colors.quiet().Render(offCardHint), width))
	}
	return lines
}

func whereShown(value protocol.ApiPushed, now time.Time) string {
	where := "on your card"
	switch {
	case !value.OnCard:
		where = "not on your card yet"
	case value.Hidden:
		where = "hidden while you are incognito"
	}
	if value.ExpiresAt == nil {
		return where
	}
	return where + ", " + until(*value.ExpiresAt, now)
}

func itemOf(value protocol.ApiValue) protocol.ApiItem {
	text := value.Text
	switch {
	case text != nil:
	case value.Count != nil && value.Max != nil:
		slots := fmt.Sprintf("%d of %d", *value.Count, *value.Max)
		text = &slots
	case value.Mood != nil:
		text = (*string)(value.Mood)
	}
	return protocol.ApiItem{
		Text: text, Subtext: value.Subtext, Fill: value.Fill, Time: value.Time, Since: value.Since,
		UsedBytes: value.UsedBytes, TotalBytes: value.TotalBytes,
	}
}
