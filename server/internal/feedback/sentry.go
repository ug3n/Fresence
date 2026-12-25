package feedback

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"slices"
	"strings"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	// Covers a server that was down for a while; older feedback is already imported or filed by hand.
	sentryWindow = "14d"
	sentryPage   = 100
)

const (
	sentryUnresolved = "unresolved"
	sentryResolved   = "resolved"
	sentryArchived   = "ignored"
)

type sentryIssue struct {
	ID        string    `json:"id"`
	Status    string    `json:"status"`
	FirstSeen time.Time `json:"firstSeen"`
	Metadata  struct {
		Message string `json:"message"`
		Summary string `json:"summary"`
		Name    string `json:"name"`
	} `json:"metadata"`
}

type sentryEvent struct {
	Tags []struct {
		Key   string `json:"key"`
		Value string `json:"value"`
	} `json:"tags"`
}

func (e sentryEvent) tag(key string) string {
	for _, t := range e.Tags {
		if t.Key == key {
			return t.Value
		}
	}
	return ""
}

func (s *Syncer) importSentry(ctx context.Context, known []Feedback) ([]Feedback, error) {
	byID := make(map[string]*Feedback, len(known))
	for i := range known {
		byID[known[i].SentryID] = &known[i]
	}
	q := url.Values{
		"query":       {"issue.category:feedback"},
		"statsPeriod": {sentryWindow},
		"sort":        {"new"},
		"limit":       {fmt.Sprint(sentryPage)},
	}
	var issues []sentryIssue
	if err := s.sentry(ctx, s.sentryPath("?"+q.Encode()), &issues); err != nil {
		return nil, fmt.Errorf("list sentry feedback: %w", err)
	}

	var imported []Feedback
	var errs []error
	for _, issue := range issues {
		text := reportText(issue.Metadata.Message, issue.Metadata.Summary)
		if f, ok := byID[issue.ID]; ok {
			if f.Title != text {
				f.Title = text
				if err := s.store.PutFeedback(ctx, *f); err != nil {
					errs = append(errs, err)
				}
			}
			continue
		}
		if issue.Status == sentryArchived {
			continue
		}
		var event sentryEvent
		if err := s.sentry(ctx, s.sentryPath(issue.ID+"/events/latest/"), &event); err != nil {
			errs = append(errs, fmt.Errorf("read sentry event of %s: %w", issue.ID, err))
			continue
		}
		f := Feedback{
			SentryID:  issue.ID,
			Code:      event.tag(s.cfg.ReportTag),
			Reporter:  protocol.Key(issue.Metadata.Name),
			Kind:      event.tag("kind"),
			Title:     text,
			Status:    protocol.FeedbackReportStatusReceived,
			CreatedAt: issue.FirstSeen,
			UpdatedAt: issue.FirstSeen,
		}
		if err := s.store.PutFeedback(ctx, f); err != nil {
			return imported, errors.Join(append(errs, err)...)
		}
		s.log.InfoContext(ctx, "feedback_imported", "sentry_issue_id", f.SentryID, "code", shortCode(f.Code), "kind", f.Kind)
		imported = append(imported, f)
	}
	return imported, errors.Join(errs...)
}

func reportText(message, summary string) string {
	if m := strings.TrimSpace(message); m != "" {
		return m
	}
	return title(summary)
}

func title(candidates ...string) string {
	var t string
	for _, c := range candidates {
		if t, _, _ = strings.Cut(strings.TrimSpace(c), "\n"); t != "" {
			break
		}
	}
	if r := []rune(t); len(r) > titleMaxRunes {
		t = strings.TrimSpace(string(r[:titleMaxRunes-1])) + "…"
	}
	if t == "" {
		return "Feedback"
	}
	return t
}

func sentryStatus(status protocol.FeedbackReportStatus) string {
	switch status {
	case protocol.FeedbackReportStatusDone:
		return sentryResolved
	case protocol.FeedbackReportStatusWontDo:
		return sentryArchived
	case protocol.FeedbackReportStatusReceived, protocol.FeedbackReportStatusPlanned, protocol.FeedbackReportStatusInProgress:
		return sentryUnresolved
	}
	return sentryUnresolved
}

// pushSentryStatus makes the Sentry status of every report on the board follow its board status, so open
// feedback in Sentry is exactly what is still open on the board.
func (s *Syncer) pushSentryStatus(ctx context.Context, reports []Feedback) error {
	want := map[string]string{}
	var ids []string
	for _, f := range reports {
		if f.ItemID == "" {
			continue
		}
		want[f.SentryID] = sentryStatus(f.Status)
		ids = append(ids, f.SentryID)
	}
	var errs []error
	for chunk := range slices.Chunk(ids, sentryPage) {
		var issues []sentryIssue
		if err := s.sentry(ctx, s.sentryPath("?"+url.Values{"group": chunk}.Encode()), &issues); err != nil {
			errs = append(errs, fmt.Errorf("read sentry status: %w", err))
			continue
		}
		for _, issue := range issues {
			status := want[issue.ID]
			if status == "" || issue.Status == status {
				continue
			}
			body := map[string]any{"status": status, "statusDetails": map[string]any{}}
			if status == sentryArchived {
				body["substatus"] = "archived_forever"
			}
			if err := s.do(ctx, http.MethodPut, s.cfg.SentryAPI+s.sentryPath(issue.ID+"/"), s.cfg.SentryToken, body, nil); err != nil {
				errs = append(errs, fmt.Errorf("set sentry status of %s: %w", issue.ID, err))
				continue
			}
			s.log.InfoContext(ctx, "feedback_sentry_status_set", "sentry_issue_id", issue.ID, "from", issue.Status, "to", status)
		}
	}
	return errors.Join(errs...)
}

func (s *Syncer) sentryPath(rest string) string {
	return "/organizations/" + s.cfg.SentryOrg + "/issues/" + rest
}

func (s *Syncer) sentry(ctx context.Context, path string, out any) error {
	return s.do(ctx, http.MethodGet, s.cfg.SentryAPI+path, s.cfg.SentryToken, nil, out)
}
