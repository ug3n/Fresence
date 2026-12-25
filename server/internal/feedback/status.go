package feedback

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"log/slog"
	"net/http"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	// 128 random bits as base64url are 22 characters.
	minReportIDBytes = 16
	maxReportIDChars = 64
)

// Reports is what the status route reads.
type Reports interface {
	ByReportID(ctx context.Context, id string) (Feedback, bool, error)
}

// StatusRoute is the pattern StatusHandler serves.
const StatusRoute = "GET /feedback/{report_id}"

// StatusHandler answers with the report that carries the id. There is no account: the id is the capability,
// so a short one is refused before any lookup.
func StatusHandler(reports Reports, log *slog.Logger) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id := r.PathValue("report_id")
		if !validReportID(id) {
			http.Error(w, "invalid report id", http.StatusBadRequest)
			return
		}
		f, found, err := reports.ByReportID(r.Context(), id)
		if err != nil {
			log.ErrorContext(r.Context(), "feedback_status_failed", "error", err.Error())
			http.Error(w, "internal error", http.StatusInternalServerError)
			return
		}
		if !found {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		w.Header().Set("Cache-Control", "no-store")
		if err := json.NewEncoder(w).Encode(report(f)); err != nil {
			log.WarnContext(r.Context(), "feedback_status_write_failed", "error", err.Error())
		}
	})
}

func validReportID(id string) bool {
	raw, err := base64.RawURLEncoding.DecodeString(id)
	return err == nil && len(raw) >= minReportIDBytes && len(id) <= maxReportIDChars
}

func report(f Feedback) protocol.FeedbackReport {
	out := protocol.FeedbackReport{
		Code: f.Code, Kind: f.Kind, Title: f.Title, Status: f.Status, CreatedAt: f.CreatedAt, UpdatedAt: f.UpdatedAt,
	}
	if f.Note != "" {
		out.Note = &f.Note
	}
	if f.FixCommit != "" {
		out.Fix = &protocol.FeedbackFix{}
		if f.FixedIn != "" {
			out.Fix.Version = &f.FixedIn
		}
	}
	return out
}
