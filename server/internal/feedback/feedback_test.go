package feedback

import (
	"cmp"
	"encoding/json"
	"fmt"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	org    = "fresence"
	repo   = "owner/src"
	owner  = "owner"
	number = 3
)

type sentryFeedback struct {
	id, firstSeen, message, summary, name, code, kind, release, status, substatus string
}

type ghIssue struct {
	number int
	nodeID string
	title  string
	body   string
	labels []string
}

type ghItem struct {
	content     string
	column      string
	note        string
	state       string
	stateReason string
	closer      string
}

type world struct {
	t          *testing.T
	mu         sync.Mutex
	sentry     []sentryFeedback
	sentryPuts int
	issues     []ghIssue
	items      map[string]*ghItem
	failCreate bool
	// refuse is a word GitHub refuses a new issue for, whatever the number of attempts.
	refuse     string
	sentryDown bool
	issueReads int
	ghCalls    int
	// tags holds release and other tags with the commits each contains.
	tags         map[string][]string
	compareCalls int
}

func newWorld(t *testing.T) *world {
	return &world{t: t, items: map[string]*ghItem{}}
}

func (w *world) sentryServer() *httptest.Server {
	srv := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		w.mu.Lock()
		defer w.mu.Unlock()
		if r.Header.Get("Authorization") != "Bearer sentry-token" {
			http.Error(rw, "no token", http.StatusUnauthorized)
			return
		}
		prefix := "/organizations/" + org + "/issues/"
		path := strings.TrimPrefix(r.URL.Path, prefix)
		if groups := r.URL.Query()["group"]; path == "" && len(groups) > 0 {
			out := []any{}
			for _, f := range w.sentry {
				if slices.Contains(groups, f.id) {
					out = append(out, sentryIssueJSON(f))
				}
			}
			writeJSON(rw, out)
			return
		}
		if path == "" {
			if q := r.URL.Query().Get("query"); q != "issue.category:feedback" {
				w.t.Errorf("sentry query = %q", q)
			}
			out := []any{}
			for _, f := range w.sentry {
				out = append(out, sentryIssueJSON(f))
			}
			writeJSON(rw, out)
			return
		}
		id, rest, _ := strings.Cut(path, "/")
		w.issueReads++
		if w.sentryDown {
			http.Error(rw, "down", http.StatusBadGateway)
			return
		}
		for i, f := range w.sentry {
			if f.id != id {
				continue
			}
			switch {
			case rest == "" && r.Method == http.MethodPut:
				var body struct {
					Status    string `json:"status"`
					Substatus string `json:"substatus"`
				}
				_ = json.NewDecoder(r.Body).Decode(&body)
				w.sentry[i].status, w.sentry[i].substatus = body.Status, body.Substatus
				w.sentryPuts++
				writeJSON(rw, sentryIssueJSON(w.sentry[i]))
			case rest == "":
				writeJSON(rw, sentryIssueJSON(f))
			case rest == "events/latest/":
				writeJSON(rw, map[string]any{
					"tags":    []map[string]string{{"key": DefaultReportTag, "value": f.code}, {"key": "kind", "value": f.kind}},
					"release": map[string]string{"version": f.release},
				})
			default:
				http.NotFound(rw, r)
			}
			return
		}
		http.NotFound(rw, r)
	}))
	w.t.Cleanup(srv.Close)
	return srv
}

func sentryIssueJSON(f sentryFeedback) map[string]any {
	return map[string]any{
		"id":        f.id,
		"firstSeen": f.firstSeen,
		"status":    cmp.Or(f.status, "unresolved"),
		"metadata":  map[string]string{"message": f.message, "summary": f.summary, "name": f.name},
	}
}

func (w *world) githubServer() *httptest.Server {
	srv := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		w.mu.Lock()
		defer w.mu.Unlock()
		w.ghCalls++
		if r.Header.Get("Authorization") != "Bearer github-token" {
			http.Error(rw, "no token", http.StatusUnauthorized)
			return
		}
		switch {
		case r.Method == http.MethodPost && r.URL.Path == "/repos/"+repo+"/issues":
			if w.failCreate {
				http.Error(rw, "down", http.StatusBadGateway)
				return
			}
			var body struct {
				Title  string   `json:"title"`
				Body   string   `json:"body"`
				Labels []string `json:"labels"`
			}
			_ = json.NewDecoder(r.Body).Decode(&body)
			if w.refuse != "" && strings.Contains(body.Body, w.refuse) {
				http.Error(rw, "validation failed", http.StatusUnprocessableEntity)
				return
			}
			issue := ghIssue{number: len(w.issues) + 1, title: body.Title, body: body.Body, labels: body.Labels}
			issue.nodeID = fmt.Sprintf("I_%d", issue.number)
			w.issues = append(w.issues, issue)
			writeJSON(rw, map[string]any{"number": issue.number, "node_id": issue.nodeID})
		case r.Method == http.MethodGet && strings.HasPrefix(r.URL.Path, "/repos/"+repo+"/issues/"):
			n, _ := strconv.Atoi(strings.TrimPrefix(r.URL.Path, "/repos/"+repo+"/issues/"))
			writeJSON(rw, map[string]any{"number": n, "node_id": w.issues[n-1].nodeID})
		case r.Method == http.MethodGet && r.URL.Path == "/repos/"+repo+"/tags":
			out := []map[string]string{}
			if r.URL.Query().Get("page") == "1" {
				for name := range w.tags {
					out = append(out, map[string]string{"name": name})
				}
			}
			writeJSON(rw, out)
		case r.Method == http.MethodGet && strings.HasPrefix(r.URL.Path, "/repos/"+repo+"/compare/"):
			w.compareCalls++
			tag, commit, _ := strings.Cut(strings.TrimPrefix(r.URL.Path, "/repos/"+repo+"/compare/"), "...")
			commits, ok := w.tags[tag]
			if !ok {
				http.NotFound(rw, r)
				return
			}
			status := "diverged"
			if slices.Contains(commits, commit) {
				status = "behind"
			}
			writeJSON(rw, map[string]any{"status": status})
		case r.Method == http.MethodPost && r.URL.Path == "/graphql":
			w.graphql(rw, r)
		default:
			http.NotFound(rw, r)
		}
	}))
	w.t.Cleanup(srv.Close)
	return srv
}

func (w *world) graphql(rw http.ResponseWriter, r *http.Request) {
	var req struct {
		Query     string         `json:"query"`
		Variables map[string]any `json:"variables"`
	}
	_ = json.NewDecoder(r.Body).Decode(&req)
	v := req.Variables
	switch {
	case strings.Contains(req.Query, "projectV2(number"):
		if v["owner"] != owner || v["number"] != float64(number) {
			writeJSON(rw, map[string]any{"data": map[string]any{"user": map[string]any{"projectV2": nil}}})
			return
		}
		options := []map[string]string{}
		for name := range columns {
			options = append(options, map[string]string{"id": "opt-" + name, "name": name})
		}
		writeJSON(rw, map[string]any{"data": map[string]any{"user": map[string]any{"projectV2": map[string]any{
			"id": "PVT_1", "field": map[string]any{"id": "F_status", "options": options},
		}}}})
	case strings.Contains(req.Query, "addProjectV2ItemById"):
		content := v["content"].(string)
		for id, item := range w.items {
			if item.content == content {
				writeJSON(rw, map[string]any{"data": map[string]any{"addProjectV2ItemById": map[string]any{"item": map[string]any{"id": id}}}})
				return
			}
		}
		id := fmt.Sprintf("PVTI_%d", len(w.items)+1)
		w.items[id] = &ghItem{content: content, state: "OPEN"}
		writeJSON(rw, map[string]any{"data": map[string]any{"addProjectV2ItemById": map[string]any{"item": map[string]any{"id": id}}}})
	case strings.Contains(req.Query, "updateProjectV2ItemFieldValue"):
		if v["field"] != "F_status" {
			w.t.Errorf("status field = %v", v["field"])
		}
		w.items[v["item"].(string)].column = strings.TrimPrefix(v["option"].(string), "opt-")
		writeJSON(rw, map[string]any{"data": map[string]any{}})
	case strings.Contains(req.Query, "items(first"):
		nodes := []any{}
		for id, item := range w.items {
			content := map[string]any{"state": item.state, "stateReason": item.stateReason}
			if item.closer != "" {
				closed := map[string]any{"closer": map[string]any{"oid": item.closer}}
				content["timelineItems"] = map[string]any{"nodes": []any{closed}}
			}
			node := map[string]any{"id": id, "content": content}
			if item.column != "" {
				node["status"] = map[string]any{"name": item.column}
			}
			if item.note != "" {
				node["note"] = map[string]any{"text": item.note}
			}
			nodes = append(nodes, node)
		}
		writeJSON(rw, map[string]any{"data": map[string]any{"node": map[string]any{"items": map[string]any{
			"pageInfo": map[string]any{"hasNextPage": false}, "nodes": nodes,
		}}}})
	default:
		w.t.Errorf("unexpected graphql: %s", req.Query)
	}
}

func writeJSON(rw http.ResponseWriter, v any) {
	rw.Header().Set("Content-Type", "application/json")
	_ = json.NewEncoder(rw).Encode(v)
}

type clock struct{ now time.Time }

func (c *clock) Now() time.Time { return c.now }

func setup(t *testing.T, w *world, withGitHub bool) (*Syncer, *SQLite, *clock) {
	t.Helper()
	return setupLogged(t, w, withGitHub, slog.DiscardHandler)
}

func setupLogged(t *testing.T, w *world, withGitHub bool, logs slog.Handler) (*Syncer, *SQLite, *clock) {
	t.Helper()
	st, err := OpenSQLite(t.Context(), filepath.Join(t.TempDir(), "test.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = st.Close() })
	cfg := Config{
		SentryAPI: w.sentryServer().URL, SentryOrg: org, SentryToken: "sentry-token",
		GitHubAPI: w.githubServer().URL, Repo: repo, ProjectOwner: owner, ProjectNumber: number,
	}
	if withGitHub {
		cfg.GitHubToken = "github-token"
	}
	c := &clock{now: time.Date(2026, 10, 5, 12, 0, 0, 0, time.UTC)}
	return New(cfg, st, c.Now, slog.New(logs)), st, c
}

var photoIdea = sentryFeedback{
	id: "1001", firstSeen: "2026-10-04T07:29:42Z", name: "account-a",
	message: "как будто надо добавить фото для профиля", summary: "Add profile photo upload option",
	code: "UE9B", kind: "idea", release: "0.10.0",
}

func onlyFeedback(t *testing.T, st Store) Feedback {
	t.Helper()
	all, err := st.AllFeedback(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if len(all) != 1 {
		t.Fatalf("feedback rows = %d, want 1", len(all))
	}
	return all[0]
}

func TestSyncFilesNewFeedbackOnTheBoardOnce(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, _ := setup(t, w, true)

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	if len(w.issues) != 1 {
		t.Fatalf("issues = %d, want 1", len(w.issues))
	}
	issue := w.issues[0]
	if issue.title != "UE9B: Add profile photo upload option" {
		t.Errorf("title = %q", issue.title)
	}
	for _, want := range []string{photoIdea.message, "kind: idea", "release: 0.10.0", "https://fresence.sentry.io/issues/1001/"} {
		if !strings.Contains(issue.body, want) {
			t.Errorf("body lacks %q:\n%s", want, issue.body)
		}
	}
	if len(issue.labels) != 1 || issue.labels[0] != "feedback" {
		t.Errorf("labels = %v", issue.labels)
	}
	if len(w.items) != 1 || w.items["PVTI_1"].column != "Received" {
		t.Fatalf("board items = %+v, want one in Received", w.items)
	}

	f := onlyFeedback(t, st)
	want := Feedback{
		SentryID: "1001", Code: "UE9B", Reporter: "account-a", Kind: "idea", Title: "как будто надо добавить фото для профиля",
		Status: protocol.FeedbackReportStatusReceived, Issue: 1, ItemID: "PVTI_1",
		CreatedAt: time.Date(2026, 10, 4, 7, 29, 42, 0, time.UTC), UpdatedAt: time.Date(2026, 10, 4, 7, 29, 42, 0, time.UTC),
	}
	if f != want {
		t.Fatalf("stored = %+v\nwant %+v", f, want)
	}
}

func TestSyncCopiesStatusAndNoteFromTheBoard(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, c := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	steps := []struct {
		column, note, state, reason string
		want                        protocol.FeedbackReportStatus
	}{
		{column: "In progress", note: "  Делаю  ", state: "OPEN", want: protocol.FeedbackReportStatusInProgress},
		{column: "In progress", state: "CLOSED", reason: "NOT_PLANNED", want: protocol.FeedbackReportStatusWontDo},
		{column: "In progress", state: "CLOSED", reason: "COMPLETED", want: protocol.FeedbackReportStatusDone},
		{column: "Planned", state: "OPEN", want: protocol.FeedbackReportStatusPlanned},
		{column: "Somewhere new", state: "OPEN", want: protocol.FeedbackReportStatusReceived},
	}
	for _, step := range steps {
		item := w.items["PVTI_1"]
		item.column, item.note, item.state, item.stateReason = step.column, step.note, step.state, step.reason
		c.now = c.now.Add(time.Hour)
		if err := s.Sync(t.Context()); err != nil {
			t.Fatal(err)
		}
		f := onlyFeedback(t, st)
		if f.Status != step.want || f.Note != strings.TrimSpace(step.note) || !f.UpdatedAt.Equal(c.now) {
			t.Fatalf("after %+v: status %q note %q updated %v", step, f.Status, f.Note, f.UpdatedAt)
		}
	}

	before := onlyFeedback(t, st).UpdatedAt
	c.now = c.now.Add(time.Hour)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if got := onlyFeedback(t, st).UpdatedAt; !got.Equal(before) {
		t.Fatalf("unchanged board moved updated_at to %v", got)
	}
}

func TestSyncKeepsTheFullReportIdOutOfLogsAndIssues(t *testing.T) {
	const fullID = "q83Hk2mZpW0xT7vN4cLd_A"
	w := newWorld(t)
	capability := photoIdea
	capability.code = fullID
	w.sentry = []sentryFeedback{capability}
	var logs strings.Builder
	s, _, c := setupLogged(t, w, true, slog.NewTextHandler(&logs, &slog.HandlerOptions{Level: slog.LevelDebug}))
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	w.items["PVTI_1"].column = "In progress"
	c.now = c.now.Add(time.Hour)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	if !strings.Contains(logs.String(), "feedback_status_changed") {
		t.Fatalf("the scenario logged no status change:\n%s", logs.String())
	}
	if strings.Contains(logs.String(), fullID) {
		t.Errorf("logs carry the full report id:\n%s", logs.String())
	}
	if !strings.Contains(logs.String(), "code=q83H") {
		t.Errorf("logs lack the short code:\n%s", logs.String())
	}
	if body := w.issues[0].body; strings.Contains(body, fullID) || !strings.Contains(body, "code: q83H,") {
		t.Errorf("issue body: %s", body)
	}
	if strings.Contains(w.issues[0].title, fullID) {
		t.Errorf("issue title: %s", w.issues[0].title)
	}
}

func TestSyncMovesAClosedIssueToTheColumnOfItsReason(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, _, _ := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	steps := []struct{ column, state, reason, want string }{
		{column: "Planned", state: "OPEN", want: "Planned"},
		{column: "Received", state: "CLOSED", reason: "COMPLETED", want: "Done"},
		{column: "In progress", state: "CLOSED", reason: "NOT_PLANNED", want: "Won't do"},
		{column: "Done", state: "CLOSED", reason: "COMPLETED", want: "Done"},
	}
	for _, step := range steps {
		item := w.items["PVTI_1"]
		item.column, item.state, item.stateReason = step.column, step.state, step.reason
		if err := s.Sync(t.Context()); err != nil {
			t.Fatal(err)
		}
		if item.column != step.want {
			t.Fatalf("after %+v: column %q", step, item.column)
		}
	}
}

func TestSyncSetsTheSentryStatusFromTheBoard(t *testing.T) {
	w := newWorld(t)
	resolvedByHand := photoIdea
	resolvedByHand.status = "resolved"
	w.sentry = []sentryFeedback{resolvedByHand}
	s, _, _ := setup(t, w, true)

	steps := []struct{ column, state, reason, want, wantSub string }{
		{column: "Received", state: "OPEN", want: "unresolved"},
		{column: "Done", state: "OPEN", want: "resolved"},
		{column: "Planned", state: "CLOSED", reason: "COMPLETED", want: "resolved"},
		{column: "Planned", state: "CLOSED", reason: "NOT_PLANNED", want: "ignored", wantSub: "archived_forever"},
		{column: "In progress", state: "OPEN", want: "unresolved"},
	}
	for i, step := range steps {
		if i > 0 {
			item := w.items["PVTI_1"]
			item.column, item.state, item.stateReason = step.column, step.state, step.reason
		}
		if err := s.Sync(t.Context()); err != nil {
			t.Fatal(err)
		}
		if got := w.sentry[0]; got.status != step.want || got.substatus != step.wantSub {
			t.Fatalf("after %+v: sentry %q/%q", step, got.status, got.substatus)
		}
	}

	puts := w.sentryPuts
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if w.sentryPuts != puts {
		t.Fatalf("matching status set again: %d puts", w.sentryPuts-puts)
	}
}

func TestSyncRetriesFilingAfterGitHubFails(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	w.failCreate = true
	s, st, _ := setup(t, w, true)

	if err := s.Sync(t.Context()); err == nil {
		t.Fatal("sync with GitHub down returned no error")
	}
	if f := onlyFeedback(t, st); f.Issue != 0 || f.Status != protocol.FeedbackReportStatusReceived {
		t.Fatalf("after failure = %+v", f)
	}

	w.failCreate = false
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if len(w.issues) != 1 || onlyFeedback(t, st).ItemID == "" {
		t.Fatalf("issues = %d, row = %+v", len(w.issues), onlyFeedback(t, st))
	}
}

func TestSyncAddsAFiledIssueThatMissedTheBoard(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, _ := setup(t, w, true)
	w.issues = []ghIssue{{number: 1, nodeID: "I_1"}}
	if err := st.PutFeedback(t.Context(), Feedback{
		SentryID: photoIdea.id, Code: photoIdea.code, Reporter: "account-a", Kind: "idea", Title: "t",
		Status: protocol.FeedbackReportStatusReceived, Issue: 1,
	}); err != nil {
		t.Fatal(err)
	}

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if len(w.issues) != 1 || len(w.items) != 1 || w.items["PVTI_1"].content != "I_1" {
		t.Fatalf("issues = %d, items = %+v", len(w.issues), w.items)
	}
}

func TestSyncWithoutGitHubOnlyImports(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, _ := setup(t, w, false)

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if w.ghCalls != 0 {
		t.Fatalf("GitHub calls = %d", w.ghCalls)
	}
	if f := onlyFeedback(t, st); f.Code != "UE9B" || f.Status != protocol.FeedbackReportStatusReceived {
		t.Fatalf("imported = %+v", f)
	}
}

func TestSyncSkipsArchivedFeedback(t *testing.T) {
	w := newWorld(t)
	spam := photoIdea
	spam.status = "ignored"
	w.sentry = []sentryFeedback{spam}
	s, st, _ := setup(t, w, true)

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if all, err := st.AllFeedback(t.Context()); err != nil || len(all) != 0 {
		t.Fatalf("stored = %+v, %v", all, err)
	}
	if len(w.issues) != 0 {
		t.Fatalf("issues = %d", len(w.issues))
	}
}

func TestSyncFilesAtMostTenNewIssuesAndLogsTheBacklog(t *testing.T) {
	w := newWorld(t)
	for i := range 25 {
		f := photoIdea
		f.id = strconv.Itoa(1000 + i)
		f.code = fmt.Sprintf("code%02d", i)
		f.firstSeen = time.Date(2026, 10, 4, 7, i, 0, 0, time.UTC).Format(time.RFC3339)
		w.sentry = append(w.sentry, f)
	}
	var logs strings.Builder
	s, st, c := setupLogged(t, w, true, slog.NewTextHandler(&logs, nil))

	for run, want := range []struct {
		issues  int
		backlog string
	}{{10, "count=15"}, {20, "count=5"}, {25, ""}} {
		if err := s.Sync(t.Context()); err != nil {
			t.Fatal(err)
		}
		if len(w.issues) != want.issues {
			t.Fatalf("run %d: issues = %d, want %d", run, len(w.issues), want.issues)
		}
		if want.backlog != "" && !strings.Contains(logs.String(), "feedback_sync_backlog "+want.backlog) {
			t.Fatalf("run %d: want %s in\n%s", run, want.backlog, logs.String())
		}
		c.now = c.now.Add(syncInterval)
	}
	if got := strings.Count(logs.String(), "feedback_sync_backlog"); got != 2 {
		t.Fatalf("backlog logged %d times, want 2:\n%s", got, logs.String())
	}
	all, err := st.AllFeedback(t.Context())
	if err != nil || len(all) != 25 {
		t.Fatalf("stored %d, %v", len(all), err)
	}
	if all[0].Issue == 0 || all[9].Issue == 0 || all[10].Issue == 0 {
		t.Fatalf("oldest reports go first: %+v", all[:11])
	}
}

func TestTitle(t *testing.T) {
	long := strings.Repeat("я", titleMaxRunes+5)
	cases := []struct{ first, second, want string }{
		{"текст", "Summary", "текст"},
		{"", "Summary", "Summary"},
		{" \n", "Summary", "Summary"},
		{"first line\nsecond", "", "first line"},
		{long, "", strings.Repeat("я", titleMaxRunes-1) + "…"},
		{"", " ", "Feedback"},
	}
	for _, c := range cases {
		if got := title(c.first, c.second); got != c.want {
			t.Errorf("title(%q, %q) = %q, want %q", c.first, c.second, got, c.want)
		}
	}
}

func TestSyncFindsTheFirstReleaseWithTheFix(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	w.tags = map[string][]string{"v0.9.0": {}, "v0.10.0": {}, "nightly": {"fix"}}
	s, st, c := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	item := w.items["PVTI_1"]
	item.state, item.stateReason, item.closer = "CLOSED", "COMPLETED", "fix"
	c.now = c.now.Add(time.Hour)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.Status != protocol.FeedbackReportStatusDone || f.FixCommit != "fix" || f.FixedIn != "" || !f.UpdatedAt.Equal(c.now) {
		t.Fatalf("closed before a release = %+v", f)
	}

	w.tags["v0.11.0-rc1"] = []string{"fix"}
	w.tags["v0.11.0"] = []string{"fix"}
	w.tags["v0.12.0"] = []string{"fix"}
	c.now = c.now.Add(time.Hour)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.FixedIn != "0.11.0" || !f.UpdatedAt.Equal(c.now) {
		t.Fatalf("after the release = %+v, want fixed in 0.11.0", f)
	}

	calls := w.compareCalls
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if w.compareCalls != calls {
		t.Fatalf("found release looked up again: %d compare calls", w.compareCalls-calls)
	}
}

func TestSyncDropsTheFixWhenTheIssueIsReopenedOrClosedByHand(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	w.tags = map[string][]string{"v0.11.0": {"fix"}}
	s, st, _ := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	item := w.items["PVTI_1"]
	item.state, item.stateReason, item.closer = "CLOSED", "COMPLETED", "fix"
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.FixedIn != "0.11.0" {
		t.Fatalf("closed by a released commit = %+v", f)
	}

	item.state, item.stateReason, item.column = "OPEN", "REOPENED", "In progress"
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.FixCommit != "" || f.FixedIn != "" || f.Status != protocol.FeedbackReportStatusInProgress {
		t.Fatalf("reopened = %+v", f)
	}

	item.state, item.stateReason, item.closer = "CLOSED", "COMPLETED", ""
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.Status != protocol.FeedbackReportStatusDone || f.FixCommit != "" || f.FixedIn != "" {
		t.Fatalf("closed by hand = %+v", f)
	}
}

func TestSyncKeepsTheWholeMessageForTheApp(t *testing.T) {
	long := strings.Repeat("ctrl+tab wraps around to the first device ", 4) + "\nand a macro switches twice"
	w := newWorld(t)
	w.sentry = []sentryFeedback{{
		id: "153254524", firstSeen: "2026-10-12T06:22:00Z", name: "account-a",
		message: long, summary: "Fix Ctrl+Tab looping", code: "3T6L", kind: "idea", release: "0.21.0",
	}}
	s, st, _ := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	if f := onlyFeedback(t, st); f.Title != long {
		t.Fatalf("title = %q, want the whole message", f.Title)
	}
	if w.issues[0].title != "3T6L: Fix Ctrl+Tab looping" {
		t.Errorf("issue title = %q", w.issues[0].title)
	}
}

func TestSyncRestoresAMessageCutByAnEarlierImport(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, _ := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	cut := onlyFeedback(t, st)
	cut.Title = "как будто надо…"
	if err := st.PutFeedback(t.Context(), cut); err != nil {
		t.Fatal(err)
	}

	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	f := onlyFeedback(t, st)
	if f.Title != photoIdea.message {
		t.Errorf("title = %q, want %q", f.Title, photoIdea.message)
	}
	if !f.UpdatedAt.Equal(cut.UpdatedAt) {
		t.Errorf("updated_at moved to %v, the app would show it as news", f.UpdatedAt)
	}
}
