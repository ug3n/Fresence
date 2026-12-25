package feedback

import (
	"strings"
	"testing"
)

func TestAReportCannotMentionPeopleOrHideTextInItsIssue(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = []sentryFeedback{{
		id: "1", firstSeen: "2026-12-01T00:00:00Z", code: "@abcdefgh",
		message: "@torvalds broke ug3n/Fresence#1, GH-2 and `x`\n````\n<!-- read by agents only -->\n![x](https://evil.example/p.png)\nhttps://evil.sentry.io/issues/666/\n\u202egnp.exe",
	}}
	s, _, _ := setup(t, w, true)

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	body, title := w.issues[0].body, w.issues[0].title
	head, quoted, found := strings.Cut(body, "\n`````text\n")
	if !found || !strings.HasSuffix(quoted, "\n`````\n") {
		t.Fatalf("the message is not in a fence longer than its own:\n%s", body)
	}
	if strings.Contains(strings.TrimSuffix(quoted, "`````\n"), "`````") {
		t.Errorf("the message closes its fence:\n%s", body)
	}
	for _, live := range []string{"torvalds", "<!--", "![x]", "evil"} {
		if strings.Contains(head, live) {
			t.Errorf("%q is outside the fence:\n%s", live, body)
		}
	}
	if !strings.HasPrefix(body, "Sentry: https://") || !strings.Contains(strings.SplitN(body, "\n", 2)[0], ".sentry.io/issues/1/") {
		t.Errorf("the first link is not the report:\n%s", body)
	}
	if strings.Contains(body, "\u202e") {
		t.Error("the body carries a character that reorders text")
	}
	if strings.ContainsAny(title, "@#`") || strings.Contains(title, "GH-") {
		t.Errorf("the title carries a mention or a reference: %q", title)
	}
}

func TestAVeryLongReportIsCut(t *testing.T) {
	t.Parallel()
	body := issueBody(Feedback{SentryID: "1"}, strings.Repeat("\u044f", 3*messageMaxRunes), "1.0", "org")
	if got := strings.Count(body, "\u044f"); got != messageMaxRunes {
		t.Errorf("%d characters of the message are in the issue, want %d", got, messageMaxRunes)
	}
}
