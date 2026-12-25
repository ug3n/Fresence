package application

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	noticeMaxChars    = 280
	noticeIDSize      = 16
	noticeReadTimeout = 5 * time.Second
	// noticeReadsPerHeartbeat keeps the cache well inside a heartbeat, so a change reaches a stream on the next one.
	noticeReadsPerHeartbeat = 5
)

var (
	errNoticeText     = errors.New("a notice is UTF-8 text of 1 to 280 characters")
	errNoticeDuration = errors.New("a notice must last a positive time")
)

// Notice is the server owner's message to everybody; the zero value is no notice.
type Notice struct {
	ID     []byte
	Text   string
	SentAt time.Time
	EndsAt time.Time
}

// NoticeStore keeps the one notice of the server.
type NoticeStore interface {
	Notice(ctx context.Context) (Notice, error)
	PutNotice(ctx context.Context, n Notice) error
	DeleteNotice(ctx context.Context) error
}

// Notices writes the notice for the operator and reads it for the streams of this replica.
type Notices struct {
	store NoticeStore
	clock platform.Clock
	log   *slog.Logger
	ttl   time.Duration

	mu     sync.Mutex
	cached Notice
	known  bool
	readAt time.Time
}

func NewNotices(store NoticeStore, clock platform.Clock, log *slog.Logger, tuning Tuning) *Notices {
	return &Notices{store: store, clock: clock, log: log, ttl: tuning.withDefaults().Heartbeat / noticeReadsPerHeartbeat}
}

// Set replaces the notice with text that ends after lasts.
func (n *Notices) Set(ctx context.Context, text string, lasts time.Duration) (Notice, error) {
	text = strings.TrimSpace(text)
	switch chars := utf8.RuneCountInString(text); {
	case !utf8.ValidString(text) || chars == 0 || chars > noticeMaxChars:
		return Notice{}, fmt.Errorf("%w, got %d", errNoticeText, chars)
	case lasts <= 0:
		return Notice{}, fmt.Errorf("%w, not %s", errNoticeDuration, lasts)
	}
	id := make([]byte, noticeIDSize)
	if _, err := rand.Read(id); err != nil {
		return Notice{}, fmt.Errorf("draw a notice id: %w", err)
	}
	now := n.clock.Now()
	notice := Notice{ID: id, Text: text, SentAt: now, EndsAt: now.Add(lasts)}
	if err := n.store.PutNotice(ctx, notice); err != nil {
		return Notice{}, fmt.Errorf("store the notice: %w", err)
	}
	return notice, nil
}

// Clear removes the notice; clearing when there is none succeeds.
func (n *Notices) Clear(ctx context.Context) error {
	if err := n.store.DeleteNotice(ctx); err != nil {
		return fmt.Errorf("delete the notice: %w", err)
	}
	return nil
}

// Current reads the stored notice, leaving out an ended one.
func (n *Notices) Current(ctx context.Context) (Notice, error) {
	stored, err := n.store.Notice(ctx)
	if err != nil {
		return Notice{}, fmt.Errorf("read the notice: %w", err)
	}
	return n.unlessEnded(stored), nil
}

// Cached is Current through a short cache shared by all streams. It reports false until a read has succeeded;
// after that a failed read keeps the last answer.
func (n *Notices) Cached(ctx context.Context) (Notice, bool) {
	n.mu.Lock()
	defer n.mu.Unlock()
	if time.Since(n.readAt) >= n.ttl {
		n.refresh(ctx)
	}
	return n.unlessEnded(n.cached), n.known
}

func (n *Notices) refresh(ctx context.Context) {
	readCtx, cancel := context.WithTimeout(ctx, noticeReadTimeout)
	defer cancel()
	stored, err := n.store.Notice(readCtx)
	if ctx.Err() != nil {
		return
	}
	// A failed read is cached too: streams queued on the lock must not each retry a database that hangs.
	n.readAt = time.Now()
	if err != nil {
		n.log.WarnContext(ctx, "delivery_notice_read_failed", "error", err.Error())
		return
	}
	n.cached, n.known = stored, true
}

func (n *Notices) unlessEnded(notice Notice) Notice {
	if !n.clock.Now().Before(notice.EndsAt) {
		return Notice{}
	}
	return notice
}
