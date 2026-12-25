package feedback

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"time"

	_ "modernc.org/sqlite"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const feedbackColumns = `sentry_id, code, reporter, kind, title, status, note, issue, item_id, fix_commit, fixed_in, created_at, updated_at`

const schema = `CREATE TABLE IF NOT EXISTS feedback (
  sentry_id  TEXT PRIMARY KEY,
  code       TEXT NOT NULL,
  reporter   TEXT NOT NULL,
  kind       TEXT NOT NULL,
  title      TEXT NOT NULL,
  status     TEXT NOT NULL,
  note       TEXT NOT NULL,
  issue      INTEGER NOT NULL,
  item_id    TEXT NOT NULL,
  fix_commit TEXT NOT NULL,
  fixed_in   TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS feedback_code ON feedback (code);`

// SQLite is the ops process's own store: the sync writes it, GET /feedback/{report_id} reads it.
type SQLite struct {
	db *sql.DB
}

func OpenSQLite(ctx context.Context, path string) (*SQLite, error) {
	db, err := sql.Open("sqlite", path+"?_foreign_keys=on&_busy_timeout=5000")
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	db.SetMaxOpenConns(1)
	if _, err := db.ExecContext(ctx, schema); err != nil {
		db.Close()
		return nil, fmt.Errorf("create schema: %w", err)
	}
	return &SQLite{db: db}, nil
}

func (s *SQLite) Close() error {
	return s.db.Close()
}

func (s *SQLite) PutFeedback(ctx context.Context, f Feedback) error {
	_, err := s.db.ExecContext(ctx,
		`INSERT INTO feedback (`+feedbackColumns+`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		 ON CONFLICT (sentry_id) DO UPDATE SET
		   title = excluded.title, status = excluded.status, note = excluded.note, issue = excluded.issue,
		   item_id = excluded.item_id, fix_commit = excluded.fix_commit, fixed_in = excluded.fixed_in,
		   updated_at = excluded.updated_at`,
		f.SentryID, f.Code, string(f.Reporter), f.Kind, f.Title, string(f.Status), f.Note, f.Issue, f.ItemID, f.FixCommit, f.FixedIn,
		f.CreatedAt.UnixMilli(), f.UpdatedAt.UnixMilli(),
	)
	if err != nil {
		return fmt.Errorf("put feedback %s: %w", f.SentryID, err)
	}
	return nil
}

func (s *SQLite) AllFeedback(ctx context.Context) ([]Feedback, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT `+feedbackColumns+` FROM feedback ORDER BY created_at`)
	if err != nil {
		return nil, fmt.Errorf("list feedback: %w", err)
	}
	defer rows.Close()
	var out []Feedback
	for rows.Next() {
		f, err := scanFeedback(rows)
		if err != nil {
			return nil, fmt.Errorf("scan feedback: %w", err)
		}
		out = append(out, f)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("list feedback: %w", err)
	}
	return out, nil
}

// ByReportID finds the report that carries the id; false when none does.
func (s *SQLite) ByReportID(ctx context.Context, id string) (Feedback, bool, error) {
	row := s.db.QueryRowContext(ctx, `SELECT `+feedbackColumns+` FROM feedback WHERE code = ?`, id)
	f, err := scanFeedback(row)
	if errors.Is(err, sql.ErrNoRows) {
		return Feedback{}, false, nil
	}
	if err != nil {
		return Feedback{}, false, fmt.Errorf("find report: %w", err)
	}
	return f, true, nil
}

type scanner interface {
	Scan(dest ...any) error
}

func scanFeedback(r scanner) (Feedback, error) {
	var f Feedback
	var reporter, status string
	var createdAt, updatedAt int64
	err := r.Scan(&f.SentryID, &f.Code, &reporter, &f.Kind, &f.Title, &status, &f.Note, &f.Issue, &f.ItemID,
		&f.FixCommit, &f.FixedIn, &createdAt, &updatedAt)
	f.Reporter = protocol.Key(reporter)
	f.Status = protocol.FeedbackReportStatus(status)
	f.CreatedAt, f.UpdatedAt = time.UnixMilli(createdAt).UTC(), time.UnixMilli(updatedAt).UTC()
	//nolint:wrapcheck // the callers wrap, and ByReportID compares with sql.ErrNoRows
	return f, err
}
