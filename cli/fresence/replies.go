//go:build linux

package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"image/color"
	"net/url"
	"strings"
	"unicode"
	"unicode/utf8"

	"charm.land/lipgloss/v2"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const replyLabelWidth = 14

var errorHints = map[protocol.ApiErrorCode]string{
	protocol.ApiErrorCodeInvalidValue: "A text or subtext is at most 200 bytes, a fill is from 0 to 1",
	protocol.ApiErrorCodeUnknownName:  "fresence set lists the values you have set",
	protocol.ApiErrorCodeUnknownTile:  "fresence act lists what can be tapped",
	protocol.ApiErrorCodeActRefused:   "fresence act lists what can be tapped",
	protocol.ApiErrorCodeBadRequest:   "The running app may be older than this command, restart it",
}

var failedLabels = map[string]string{"set": "Not set", "clear": "Not cleared", "act": "Not done"}

func (p palette) reply(tone color.Color, label, body, detail, hint string) string {
	head := lipgloss.NewStyle().Foreground(tone)
	text := head.Render("●") + " " + pad(head.Bold(true).Render(label), replyLabelWidth, lipgloss.NewStyle()) + body
	if detail != "" {
		text += "   " + p.quiet().Render(detail)
	}
	if hint != "" {
		text += "\n" + strings.Repeat(" ", replyLabelWidth+2) + p.quiet().Render(hint)
	}
	return text + "\n"
}

func (p palette) failure(command, message, hint string) string {
	label := failedLabels[command]
	if label == "" {
		label = "Error"
	}
	return p.reply(p.bad, label, sentence(printableText(message)), "", hint)
}

func errorReply(out output, args []string, err error) string {
	report := ""
	if isBug(err) {
		report = "This looks like a bug in Fresence. Report it, the details are filled in:\n" + reportLink(args[0], err) + "\n"
	}
	if out.term == nil {
		return fmt.Sprintf("fresence: %v\n", err) + report
	}
	message, hint := err.Error(), ""
	var refused *refusedError
	if errors.As(err, &refused) {
		message = refused.reply.Message
		hint = hintFor(refused.reply.Code, args)
	}
	return out.term.colors().failure(args[0], message, hint) + report
}

func hintFor(code protocol.ApiErrorCode, args []string) string {
	if code != protocol.ApiErrorCodeInvalidName || args[0] != "set" || len(args) < 2 {
		return errorHints[code]
	}
	if name := allowedName(args[1]); name != "" {
		return "Try fresence set " + name
	}
	return ""
}

func allowedName(name string) string {
	allowed := strings.Map(func(r rune) rune {
		if r >= 'a' && r <= 'z' || r >= '0' && r <= '9' || r == '-' || r == '_' {
			return r
		}
		return '-'
	}, strings.ToLower(name))
	return strings.Trim(allowed[:min(len(allowed), maxNameWidth)], "-")
}

func isBug(err error) bool {
	var refused *refusedError
	var unreadable *unreadableError
	var crash *crashError
	return errors.As(err, &crash) || errors.As(err, &unreadable) || errors.As(err, &refused) && refused.reply.Code == protocol.ApiErrorCodeInternal
}

// The fields are the ids in .github/ISSUE_TEMPLATE/bug.yml. The arguments stay out: the issue is public.
func reportLink(name string, err error) string {
	fields := url.Values{
		"template": {"bug.yml"},
		"version":  {version},
		"platform": {"Linux"},
		"logs":     {fmt.Sprintf("fresence %s: %v", name, err)},
	}
	return "https://github.com/ug3n/Fresence/issues/new?" + fields.Encode()
}

func usageReply(out output, name string, err error) string {
	usage, help := "fresence <command>", "fresence --help"
	if v := findVerb(name); v != nil {
		usage, help = v.usage(), "fresence "+v.name+" --help"
	}
	if out.term == nil {
		return fmt.Sprintf("fresence: %v\nusage: %s\nmore: %s\n", err, usage, help)
	}
	return out.term.colors().failure(name, err.Error(), "Try "+help)
}

func sentence(text string) string {
	first, size := utf8.DecodeRuneInString(text)
	return string(unicode.ToUpper(first)) + text[size:]
}

func printJSON(out output, ok json.RawMessage) error {
	_, err := fmt.Fprintf(out, "%s\n", ok)
	return err
}

func printCleared(out output, name string) error {
	if out.term == nil {
		return nil
	}
	colors := out.term.colors()
	_, err := fmt.Fprint(out, colors.reply(colors.good, "Cleared", strong.Render(name), "", ""))
	return err
}
