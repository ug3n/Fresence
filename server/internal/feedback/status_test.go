package feedback

import (
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const reportID = "q83Hk2mZpW0xT7vN4cLd_A"

func serveStatus(t *testing.T, st *SQLite) *httptest.Server {
	t.Helper()
	mux := http.NewServeMux()
	mux.Handle(StatusRoute, StatusHandler(st, slog.New(slog.DiscardHandler)))
	srv := httptest.NewServer(mux)
	t.Cleanup(srv.Close)
	return srv
}

func fetchStatus(t *testing.T, srv *httptest.Server, id string) (int, []byte) {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, srv.URL+"/feedback/"+id, nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	body, err := io.ReadAll(res.Body)
	if err != nil {
		t.Fatal(err)
	}
	return res.StatusCode, body
}

func TestStatusOfASyncedReportFixedInAVersion(t *testing.T) {
	w := newWorld(t)
	idea := photoIdea
	idea.code = reportID
	w.sentry = []sentryFeedback{idea}
	w.tags = map[string][]string{"v0.10.0": {"fix"}}
	s, st, c := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	item := w.items["PVTI_1"]
	item.note, item.state, item.stateReason, item.closer = "Fixed it", "CLOSED", "COMPLETED", "fix"
	c.now = c.now.Add(time.Hour)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	code, body := fetchStatus(t, serveStatus(t, st), reportID)

	var got protocol.FeedbackReport
	if err := json.Unmarshal(body, &got); err != nil {
		t.Fatal(err)
	}
	if code != http.StatusOK || got.Status != protocol.FeedbackReportStatusDone || got.Kind != "idea" ||
		got.Title != idea.message || got.Note == nil || *got.Note != "Fixed it" || got.Fix == nil ||
		got.Fix.Version == nil || *got.Fix.Version != "0.10.0" || !got.UpdatedAt.Equal(c.now) {
		t.Fatalf("got %d %s", code, body)
	}
}

func TestStatusOfAnUnknownIDIsNotFound(t *testing.T) {
	w := newWorld(t)
	_, st, _ := setup(t, w, false)

	code, _ := fetchStatus(t, serveStatus(t, st), reportID)

	if code != http.StatusNotFound {
		t.Fatalf("got %d", code)
	}
}

func TestShortIDsAreRefusedWithoutALookup(t *testing.T) {
	w := newWorld(t)
	w.sentry = []sentryFeedback{photoIdea}
	s, st, _ := setup(t, w, false)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}
	srv := serveStatus(t, st)

	for _, id := range []string{photoIdea.code, "q83Hk2mZpW0xT7vN4cL", "q83Hk2mZpW0xT7vN4cL+dA"} {
		if code, _ := fetchStatus(t, srv, id); code != http.StatusBadRequest {
			t.Fatalf("%q: got %d, want 400 even though a report with the 4 character code exists", id, code)
		}
	}
}

func TestReportWithoutTheTagIsSyncedButNotServed(t *testing.T) {
	w := newWorld(t)
	untagged := photoIdea
	untagged.code = ""
	w.sentry = []sentryFeedback{untagged}
	s, st, _ := setup(t, w, true)
	if err := s.Sync(t.Context()); err != nil {
		t.Fatal(err)
	}

	if f := onlyFeedback(t, st); f.Issue == 0 || f.Code != "" {
		t.Fatalf("the report was not filed on the board: %+v", f)
	}
	srv := serveStatus(t, st)
	for _, id := range []string{"", reportID, "AAAAAAAAAAAAAAAAAAAAAA"} {
		if code, _ := fetchStatus(t, srv, id); code == http.StatusOK {
			t.Fatalf("%q: an untagged report was served", id)
		}
	}
}
