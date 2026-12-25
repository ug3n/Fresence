// Package feedback mirrors user feedback from Sentry to GitHub issues on a Projects board and reads back
// the status the author sets there, so the app can show reporters what happened to their report. Sentry gets
// that status back as resolved, archived or unresolved.
package feedback

import (
	"bytes"
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"slices"
	"strings"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	SentryAPI = "https://de.sentry.io/api/0"
	GitHubAPI = "https://api.github.com"

	syncInterval   = 5 * time.Minute
	requestTimeout = 30 * time.Second
	maxResponse    = 4 << 20
	titleMaxRunes  = 80
	issueLabel     = "feedback"
	// A sync files at most this many new issues, the rest wait for the next one: 10 every 5 minutes is far
	// above the handful of reports a day the app gets, and bounds what spam can file to 120 an hour.
	maxNewIssuesPerSync    = 10
	maxFileAttemptsPerSync = 3 * maxNewIssuesPerSync

	DefaultReportTag = "report_id"
	titleIDLength    = 4
)

type Config struct {
	SentryAPI     string
	SentryOrg     string
	SentryToken   string
	GitHubAPI     string
	GitHubToken   string
	Repo          string
	ProjectOwner  string
	ProjectNumber int
	// ReportTag is the Sentry tag that carries the report id; DefaultReportTag unless set.
	ReportTag string
}

// Feedback is one Sentry user feedback mirrored to a GitHub issue. Reporter is the account the app wrote
// into the Sentry name field: anyone can send any name, so it is unverified metadata and gates nothing; the
// status route is capability-only, the report id in Code is the secret. FixCommit closed the issue as
// completed, FixedIn is the first release tag containing it.
type Feedback struct {
	SentryID  string
	Code      string
	Reporter  protocol.Key
	Kind      string
	Title     string
	Status    protocol.FeedbackReportStatus
	Note      string
	Issue     int
	ItemID    string
	FixCommit string
	FixedIn   string
	CreatedAt time.Time
	UpdatedAt time.Time
}

// Store is what the sync reads and writes. Feedback.Code holds the report id the app sent as a Sentry tag.
type Store interface {
	PutFeedback(ctx context.Context, f Feedback) error
	AllFeedback(ctx context.Context) ([]Feedback, error)
}

type Syncer struct {
	cfg   Config
	store Store
	now   func() time.Time
	log   *slog.Logger
	http  *http.Client
	board *board
	// failedAt orders the reports whose last filing failed, the longest ago first; the rest are absent.
	failedAt map[string]int
	failures int
}

func New(cfg Config, st Store, now func() time.Time, log *slog.Logger) *Syncer {
	if cfg.SentryAPI == "" {
		cfg.SentryAPI = SentryAPI
	}
	if cfg.GitHubAPI == "" {
		cfg.GitHubAPI = GitHubAPI
	}
	cfg.ReportTag = cmp.Or(cfg.ReportTag, DefaultReportTag)
	return &Syncer{cfg: cfg, store: st, now: now, log: log, http: &http.Client{Timeout: requestTimeout}, failedAt: map[string]int{}}
}

func (s *Syncer) Run(ctx context.Context) {
	ticker := time.NewTicker(syncInterval)
	defer ticker.Stop()
	for {
		if err := s.Sync(ctx); err != nil && ctx.Err() == nil {
			s.log.WarnContext(ctx, "feedback_sync_failed", "error", err.Error())
		}
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}

// Sync imports new Sentry feedback, files an issue on the board for each report that has none yet and
// copies status and note from the board. Without a GitHub token it only imports.
func (s *Syncer) Sync(ctx context.Context) error {
	reports, err := s.store.AllFeedback(ctx)
	if err != nil {
		return err
	}
	imported, importErr := s.importSentry(ctx, reports)
	reports = append(reports, imported...)
	if s.cfg.GitHubToken == "" {
		return importErr
	}

	if s.board == nil {
		b, err := s.loadBoard(ctx)
		if err != nil {
			return errors.Join(importErr, fmt.Errorf("load board: %w", err))
		}
		s.board = b
	}
	errs := []error{importErr, s.fileReports(ctx, reports, importErr == nil)}
	errs = append(errs, s.pullBoard(ctx, reports), s.pushSentryStatus(ctx, reports))
	return errors.Join(errs...)
}

// A report is closed when its feedback was deleted in Sentry before it got a board item.
func (f Feedback) closed() bool {
	return f.ItemID == "" && f.Status == protocol.FeedbackReportStatusWontDo
}

// fileReports files the reports without an issue. A report missing in Sentry counts as deleted only when Sentry has just
// listed the feedback: with a wrong organization every report is missing.
func (s *Syncer) fileReports(ctx context.Context, reports []Feedback, listed bool) error {
	var errs []error
	filed, attempts, backlog := 0, 0, 0
	for _, f := range s.unfiled(reports) {
		needsIssue := f.Issue == 0
		if needsIssue {
			if filed >= maxNewIssuesPerSync || attempts >= maxFileAttemptsPerSync {
				backlog++
				continue
			}
			attempts++
		}
		err := s.file(ctx, f)
		if listed && f.Issue == 0 && deletedInSentry(err) {
			err = s.closeDeleted(ctx, f)
		}
		if needsIssue && f.Issue != 0 {
			filed++
		}
		if err != nil {
			s.failures++
			s.failedAt[f.SentryID] = s.failures
			errs = append(errs, fmt.Errorf("file %s: %w", f.SentryID, err))
			continue
		}
		delete(s.failedAt, f.SentryID)
	}
	if backlog > 0 {
		s.log.WarnContext(ctx, "feedback_sync_backlog", "count", backlog)
	}
	return errors.Join(errs...)
}

// unfiled lists the open reports without a board item, those that failed before last.
func (s *Syncer) unfiled(reports []Feedback) []*Feedback {
	var out []*Feedback
	for i := range reports {
		if reports[i].ItemID == "" && !reports[i].closed() {
			out = append(out, &reports[i])
		}
	}
	slices.SortStableFunc(out, func(a, b *Feedback) int {
		return cmp.Compare(s.failedAt[a.SentryID], s.failedAt[b.SentryID])
	})
	return out
}

func (s *Syncer) closeDeleted(ctx context.Context, f *Feedback) error {
	f.Status, f.UpdatedAt = protocol.FeedbackReportStatusWontDo, s.now()
	if err := s.store.PutFeedback(ctx, *f); err != nil {
		return err
	}
	s.log.InfoContext(ctx, "feedback_deleted_in_sentry", "sentry_issue_id", f.SentryID, "code", shortCode(f.Code))
	return nil
}

func (s *Syncer) file(ctx context.Context, f *Feedback) error {
	var nodeID string
	if f.Issue == 0 {
		var issue sentryIssue
		if err := s.sentry(ctx, s.sentryPath(f.SentryID+"/"), &issue); err != nil {
			return fmt.Errorf("%w: %w", errReadReport, err)
		}
		var event struct {
			sentryEvent
			Release struct {
				Version string `json:"version"`
			} `json:"release"`
		}
		if err := s.sentry(ctx, s.sentryPath(f.SentryID+"/events/latest/"), &event); err != nil {
			return fmt.Errorf("read sentry event: %w", err)
		}
		var created struct {
			Number int    `json:"number"`
			NodeID string `json:"node_id"`
		}
		body := map[string]any{
			"title":  issueTitle(f.Code, title(issue.Metadata.Summary, issue.Metadata.Message)),
			"body":   issueBody(*f, issue.Metadata.Message, event.Release.Version, s.cfg.SentryOrg),
			"labels": []string{issueLabel},
		}
		if err := s.github(ctx, http.MethodPost, "/repos/"+s.cfg.Repo+"/issues", body, &created); err != nil {
			return fmt.Errorf("create issue: %w", err)
		}
		f.Issue, nodeID = created.Number, created.NodeID
		if err := s.store.PutFeedback(ctx, *f); err != nil {
			return err
		}
		s.log.InfoContext(ctx, "feedback_issue_filed", "sentry_issue_id", f.SentryID, "code", shortCode(f.Code), "issue_number", f.Issue)
	} else {
		var issue struct {
			NodeID string `json:"node_id"`
		}
		if err := s.github(ctx, http.MethodGet, fmt.Sprintf("/repos/%s/issues/%d", s.cfg.Repo, f.Issue), nil, &issue); err != nil {
			return fmt.Errorf("read issue: %w", err)
		}
		nodeID = issue.NodeID
	}

	var added struct {
		AddProjectV2ItemByID struct {
			Item struct {
				ID string `json:"id"`
			} `json:"item"`
		} `json:"addProjectV2ItemById"`
	}
	if err := s.graphql(ctx, addItemMutation, map[string]any{"project": s.board.id, "content": nodeID}, &added); err != nil {
		return fmt.Errorf("add to board: %w", err)
	}
	itemID := added.AddProjectV2ItemByID.Item.ID
	if err := s.setColumn(ctx, itemID, receivedColumn); err != nil {
		return fmt.Errorf("set board status: %w", err)
	}
	f.ItemID = itemID
	return s.store.PutFeedback(ctx, *f)
}

// shortCode is the part of a report id that logs and GitHub may carry: the full id is a capability.
func shortCode(reportID string) string {
	return reportID[:min(len(reportID), titleIDLength)]
}

func (s *Syncer) github(ctx context.Context, method, path string, body, out any) error {
	return s.do(ctx, method, s.cfg.GitHubAPI+path, s.cfg.GitHubToken, body, out)
}

func (s *Syncer) graphql(ctx context.Context, query string, vars map[string]any, data any) error {
	var out struct {
		Data   json.RawMessage `json:"data"`
		Errors []struct {
			Message string `json:"message"`
		} `json:"errors"`
	}
	if err := s.github(ctx, http.MethodPost, "/graphql", map[string]any{"query": query, "variables": vars}, &out); err != nil {
		return err
	}
	if len(out.Errors) > 0 {
		return fmt.Errorf("graphql: %s", out.Errors[0].Message)
	}
	if data == nil {
		return nil
	}
	return json.Unmarshal(out.Data, data)
}

var errReadReport = errors.New("read sentry issue")

type statusError struct {
	code int
	text string
}

func (e *statusError) Error() string {
	return e.text
}

// deletedInSentry reports whether Sentry answered that it has no such report.
func deletedInSentry(err error) bool {
	var status *statusError
	return errors.Is(err, errReadReport) && errors.As(err, &status) && status.code == http.StatusNotFound
}

func (s *Syncer) do(ctx context.Context, method, url, token string, body, out any) error {
	var reader io.Reader
	if body != nil {
		data, err := json.Marshal(body)
		if err != nil {
			return err
		}
		reader = bytes.NewReader(data)
	}
	req, err := http.NewRequestWithContext(ctx, method, url, reader)
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Accept", "application/json")
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := s.http.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	data, err := io.ReadAll(io.LimitReader(resp.Body, maxResponse))
	if err != nil {
		return err
	}
	if resp.StatusCode/100 != 2 {
		reply := strings.TrimSpace(string(data[:min(len(data), 200)]))
		return &statusError{code: resp.StatusCode, text: fmt.Sprintf("%s %s: %d %s", method, req.URL.Path, resp.StatusCode, reply)}
	}
	if out == nil {
		return nil
	}
	return json.Unmarshal(data, out)
}
