package feedback

import (
	"cmp"
	"fmt"
	"strings"
	"unicode"
)

const messageMaxRunes = 8000

// inertInTitle keeps a title readable while GitHub finds no mention, reference or code span in it.
var inertInTitle = strings.NewReplacer("@", "\uff20", "#", "\uff03", "GH-", "GH\u2011", "gh-", "gh\u2011", "`", "'")

func issueTitle(reportID, title string) string {
	if reportID != "" {
		title = shortCode(reportID) + ": " + title
	}
	return inertInTitle.Replace(strings.Join(strings.Fields(plain(title)), " "))
}

// issueBody starts with the Sentry link, since the tools of the author take the first one, and keeps everything the
// sender wrote inside code.
func issueBody(f Feedback, message, release, org string) string {
	var b strings.Builder
	fmt.Fprintf(&b, "Sentry: https://%s.sentry.io/issues/%s/\n", org, f.SentryID)
	details := fmt.Sprintf("kind: %s, code: %s, release: %s", cmp.Or(f.Kind, "-"), cmp.Or(shortCode(f.Code), "-"), cmp.Or(release, "-"))
	fmt.Fprintf(&b, "`%s`\n\n", strings.ReplaceAll(strings.Join(strings.Fields(plain(details)), " "), "`", "'"))
	b.WriteString("Written by a user of the app:\n\n")
	message = plain(message)
	if r := []rune(message); len(r) > messageMaxRunes {
		message = string(r[:messageMaxRunes]) + "\n[cut]"
	}
	fence := fenceFor(message)
	fmt.Fprintf(&b, "%stext\n%s\n%s\n", fence, message, fence)
	return b.String()
}

func fenceFor(text string) string {
	longest, run := 0, 0
	for _, r := range text {
		if r == '`' {
			run++
			longest = max(longest, run)
		} else {
			run = 0
		}
	}
	return strings.Repeat("`", max(3, longest+1))
}

// plain drops the control and format characters, which can hide or reorder text, except the joiners that emoji and some
// scripts need.
func plain(text string) string {
	text = strings.ReplaceAll(text, "\r\n", "\n")
	return strings.Map(func(r rune) rune {
		switch {
		case r == '\n' || r == '\t' || r == '\u200c' || r == '\u200d':
			return r
		case r == '\r':
			return '\n'
		case unicode.In(r, unicode.Cc, unicode.Cf):
			return -1
		default:
			return r
		}
	}, text)
}
