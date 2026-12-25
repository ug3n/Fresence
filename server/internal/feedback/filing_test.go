package feedback

import (
	"fmt"
	"slices"
	"strings"
	"testing"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

func reportsOf(n int, message string) []sentryFeedback {
	var out []sentryFeedback
	for i := range n {
		out = append(out, sentryFeedback{id: fmt.Sprint(100 + i), firstSeen: "2026-12-01T00:00:00Z", message: message, code: fmt.Sprintf("spam-%d", i)})
	}
	return out
}

var honest = sentryFeedback{id: "999", firstSeen: "2026-12-02T00:00:00Z", message: "the app crashes on start", code: "honest-report"}

func (w *world) filed(message string) bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	return slices.ContainsFunc(w.issues, func(i ghIssue) bool { return strings.Contains(i.body, message) })
}

func TestReportsDeletedInSentryDoNotStopTheOnesAfterThem(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = reportsOf(2*maxNewIssuesPerSync, "buy now")
	s, st, c := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	w.mu.Lock()
	w.sentry = []sentryFeedback{honest}
	w.mu.Unlock()

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if !w.filed(honest.message) {
		t.Fatal("the honest report has no issue after the author deleted the spam in Sentry")
	}
	all, err := st.AllFeedback(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	closed := 0
	for _, f := range all {
		if f.ItemID == "" && f.Status == protocol.FeedbackReportStatusWontDo && f.UpdatedAt.Equal(c.now) {
			closed++
		}
	}
	if closed != maxNewIssuesPerSync {
		t.Errorf("closed reports = %d, want %d", closed, maxNewIssuesPerSync)
	}

	reads := w.issueReads
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if w.issueReads != reads {
		t.Errorf("reports deleted in Sentry were read again %d times", w.issueReads-reads)
	}
}

func TestAReportSentryFailsToAnswerForIsFiledLater(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = []sentryFeedback{honest}
	s, st, _ := setup(t, w, false)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	s.cfg.GitHubToken = "github-token"
	w.sentryDown = true
	if err := s.Sync(t.Context()); err == nil {
		t.Fatal("no error while Sentry is down")
	}
	if f := onlyFeedback(t, st); f.Status != protocol.FeedbackReportStatusReceived {
		t.Fatalf("status = %q, want the report still open", f.Status)
	}

	w.sentryDown = false
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if !w.filed(honest.message) {
		t.Error("the report has no issue after Sentry came back")
	}
}

func TestReportsGitHubRefusesDoNotTakeTheSlotsOfTheOnesAfterThem(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = append(reportsOf(maxNewIssuesPerSync, "buy now"), honest)
	w.refuse = "buy now"
	s, _, _ := setup(t, w, true)

	if err := s.Sync(t.Context()); err == nil {
		t.Fatal("no error for the refused reports")
	}
	if !w.filed(honest.message) {
		t.Error("the refused reports took every slot of the sync")
	}
}

func TestReportsThatFailedGoAfterTheUntriedOnes(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = append(reportsOf(maxFileAttemptsPerSync, "buy now"), honest)
	w.refuse = "buy now"
	s, _, _ := setup(t, w, true)

	_ = s.Sync(t.Context())
	if w.filed(honest.message) {
		t.Fatalf("a sync tried more than %d reports", maxFileAttemptsPerSync)
	}
	_ = s.Sync(t.Context())
	if !w.filed(honest.message) {
		t.Error("the untried report waits behind the ones that failed")
	}
}

func TestAReportIsNotClosedWhileSentryDoesNotListTheFeedback(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	w.sentry = []sentryFeedback{honest}
	s, st, _ := setup(t, w, false)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	s.cfg.GitHubToken = "github-token"
	s.cfg.SentryOrg = "typo"

	if err := s.Sync(t.Context()); err == nil {
		t.Fatal("no error for an organization that does not exist")
	}
	if f := onlyFeedback(t, st); f.Status != protocol.FeedbackReportStatusReceived {
		t.Errorf("status = %q, want the report still open", f.Status)
	}
}
