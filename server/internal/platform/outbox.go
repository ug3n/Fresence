package platform

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgtype"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"
	"go.opentelemetry.io/otel/attribute"
	"go.opentelemetry.io/otel/codes"
	"go.opentelemetry.io/otel/trace"
	"google.golang.org/protobuf/proto"

	"github.com/ug3n/Fresence/server/internal/platform/internal/db"
)

const (
	outboxChannel   = "outbox"
	relayLockKey    = 7_310_001
	relayBatch      = 100
	relayPoll       = 5 * time.Second
	relayRetry      = time.Second
	cleanupInterval = time.Hour
	// The timeout stays below the age, so reads of the span never overlap.
	spanAge     = time.Second
	spanTimeout = 500 * time.Millisecond
)

// MaxEventBytes keeps an event under the 1 MiB NATS max_payload: the relay publishes in id order,
// so a row the bus refuses would hold back every event after it.
const MaxEventBytes = 512 << 10

var (
	errNotEventSubject = errors.New("subject outside " + streamSubjects)
	ErrEventTooLarge   = errors.New("event exceeds the size limit")
)

type Outbox struct{ clock Clock }

func NewOutbox(clock Clock) Outbox { return Outbox{clock: clock} }

// Add records the event in the transaction of ctx; the relay publishes it after commit.
func (o Outbox) Add(ctx context.Context, subject string, event proto.Message) error {
	tx, ok := txFrom(ctx)
	if !ok {
		return ErrNoTx
	}
	if !strings.HasPrefix(subject, "events.") {
		return fmt.Errorf("%w: %s", errNotEventSubject, subject)
	}
	payload, err := proto.Marshal(event)
	if err != nil {
		return fmt.Errorf("marshal %s: %w", subject, err)
	}
	if len(payload) > MaxEventBytes {
		return fmt.Errorf("%w: %s of %d bytes", ErrEventTooLarge, subject, len(payload))
	}
	q := db.New(tx)
	if err := q.AddOutbox(ctx, db.AddOutboxParams{Subject: subject, Payload: payload, Traceparent: traceparentOf(ctx), CreatedAt: pgtype.Timestamptz{Time: o.clock.Now(), Valid: true}}); err != nil {
		return fmt.Errorf("outbox insert: %w", err)
	}
	if err := q.NotifyOutbox(ctx); err != nil {
		return fmt.Errorf("outbox notify: %w", err)
	}
	return nil
}

// OutboxSpan tells whether the outbox holds too much to take more. It measures the ids from the first row to the
// last, which costs the same at any size, at most once per spanAge for all callers.
type OutboxSpan struct {
	pool  *pgxpool.Pool
	log   *slog.Logger
	clock Clock

	mu     sync.Mutex
	readAt time.Time
	over   bool
	logged bool
}

func NewOutboxSpan(pool *pgxpool.Pool, log *slog.Logger, clock Clock) *OutboxSpan {
	return &OutboxSpan{pool: pool, log: log, clock: clock}
}

// Over reports whether the outbox spans more than limit rows. One caller reads, the others get the last answer;
// a failed or slow read answers no.
func (s *OutboxSpan) Over(ctx context.Context, limit int64) bool {
	s.mu.Lock()
	now := s.clock.Now()
	if now.Sub(s.readAt) < spanAge {
		defer s.mu.Unlock()
		return s.over
	}
	s.readAt = now
	s.mu.Unlock()

	// The answer is shared, so the caller that reads it must not cancel it.
	read, cancel := context.WithTimeout(context.WithoutCancel(ctx), spanTimeout)
	defer cancel()
	rows, err := db.New(s.pool).OutboxSpan(read)

	s.mu.Lock()
	defer s.mu.Unlock()
	if err != nil {
		s.log.WarnContext(ctx, "outbox_span_failed", "error", err.Error())
		s.over = false
		return false
	}
	s.over = rows > limit
	if s.over != s.logged {
		s.logged = s.over
		if s.over {
			s.log.WarnContext(ctx, "outbox_full", "rows", rows, "limit", limit)
		} else {
			s.log.InfoContext(ctx, "outbox_no_longer_full", "rows", rows, "limit", limit)
		}
	}
	return s.over
}

// Relay publishes committed outbox rows in id order and deletes them. A session advisory lock keeps it
// to one replica; a crash between the publish ack and the delete republishes, and the stream drops the
// repeat by Nats-Msg-Id or, past its duplicate window, the inbox does.
type Relay struct {
	pool  *pgxpool.Pool
	bus   *Bus
	log   *slog.Logger
	clock Clock

	afterPublish func(ids []int64)
	cancel       context.CancelFunc
	done         sync.WaitGroup
	lastCleanup  time.Time
	inboxEvery   time.Duration
}

func NewRelay(pool *pgxpool.Pool, bus *Bus, log *slog.Logger, clock Clock) *Relay {
	return &Relay{pool: pool, bus: bus, log: log, clock: clock, afterPublish: func([]int64) {}, inboxEvery: inboxCleanupEvery}
}

func (r *Relay) Start(ctx context.Context) error {
	ctx, cancel := context.WithCancel(context.WithoutCancel(ctx))
	r.cancel = cancel
	r.done.Go(func() {
		for ctx.Err() == nil {
			if err := r.lead(ctx); err != nil && ctx.Err() == nil {
				r.log.WarnContext(ctx, "outbox_relay_failed", "error", err.Error())
				sleep(ctx, relayRetry)
			}
		}
	})
	return nil
}

func (r *Relay) Stop(context.Context) error {
	r.cancel()
	r.done.Wait()
	return nil
}

func (r *Relay) lead(ctx context.Context) error {
	pooled, err := r.pool.Acquire(ctx)
	if err != nil {
		return fmt.Errorf("acquire: %w", err)
	}
	// The lock lives as long as this session, so the connection is closed rather than returned.
	conn := pooled.Hijack()
	defer conn.Close(context.WithoutCancel(ctx))
	// A standby waits here for as long as another replica leads.
	if _, err := conn.Exec(ctx, "SET statement_timeout = 0; SET lock_timeout = 0"); err != nil {
		return fmt.Errorf("lift limits: %w", err)
	}
	if _, err := conn.Exec(ctx, "SELECT pg_advisory_lock($1)", relayLockKey); err != nil {
		return fmt.Errorf("relay lock: %w", err)
	}
	if _, err := conn.Exec(ctx, "LISTEN "+outboxChannel); err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	r.log.InfoContext(ctx, "outbox_relay_leading")
	cleaning, stopCleaning := context.WithCancel(ctx)
	var cleaner sync.WaitGroup
	defer func() {
		stopCleaning()
		cleaner.Wait()
	}()
	leftover, err := db.New(r.pool).LastUnpublishedOutbox(ctx)
	if err != nil {
		return fmt.Errorf("outbox head: %w", err)
	}
	// Only past what a crashed leader can have left: the drain republishes it, and the cleanup must count it.
	// Not after a drain that found nothing more, which a steady flood never lets happen.
	startCleaner := sync.OnceFunc(func() { cleaner.Go(func() { r.cleanInbox(cleaning) }) })
	// A stream that is full from the start refuses the first publish, so no drain would report an
	// empty leftover as passed.
	if leftover == 0 {
		startCleaner()
	}
	for {
		err := r.drain(ctx, leftover, startCleaner)
		var refused *jetstream.APIError
		if err != nil && !errors.As(err, &refused) {
			return err
		}
		r.cleanup(ctx)
		if refused != nil {
			r.log.WarnContext(ctx, "outbox_publish_refused", "error", err.Error())
			err = listen(ctx, conn, relayRetry, false)
		} else {
			err = listen(ctx, conn, relayPoll, true)
		}
		if err != nil || ctx.Err() != nil {
			return err
		}
	}
}

// listen reads the notifications of conn for d, or until the first one with wake.
func listen(ctx context.Context, conn *pgx.Conn, d time.Duration, wake bool) error {
	wait, cancel := context.WithTimeout(ctx, d)
	defer cancel()
	for {
		_, err := conn.WaitForNotification(wait)
		switch {
		case ctx.Err() != nil || errors.Is(err, context.DeadlineExceeded):
			return nil
		case err != nil:
			return fmt.Errorf("wait for outbox: %w", err)
		case wake:
			return nil
		}
	}
}

// drain publishes until the outbox is empty and calls passed once every row up to the id leftover is gone.
func (r *Relay) drain(ctx context.Context, leftover int64, passed func()) error {
	q := db.New(r.pool)
	for {
		rows, err := q.UnpublishedOutbox(ctx, relayBatch)
		if err != nil {
			return fmt.Errorf("outbox read: %w", err)
		}
		if len(rows) == 0 {
			passed()
			return nil
		}
		ids := make([]int64, 0, len(rows))
		var failed error
		for _, row := range rows {
			if failed = r.publish(ctx, row); failed != nil {
				break
			}
			ids = append(ids, row.ID)
		}
		if failed == nil {
			r.afterPublish(ids)
		}
		// A full stream refuses the middle of a batch; kept, the head would be published again forever.
		if err := r.forget(ctx, ids); err != nil {
			return err
		}
		if len(ids) > 0 && ids[len(ids)-1] >= leftover {
			passed()
		}
		if failed != nil {
			return failed
		}
	}
}

func (r *Relay) forget(ctx context.Context, ids []int64) error {
	if err := db.New(r.pool).DeleteRelayedOutbox(ctx, ids); err != nil {
		return fmt.Errorf("outbox delete: %w", err)
	}
	return nil
}

// publish continues the trace stored with the row, so any replica relays into the trace of the
// request that committed the event.
func (r *Relay) publish(ctx context.Context, row db.UnpublishedOutboxRow) error {
	id := strconv.FormatInt(row.ID, 10)
	ctx, span := r.bus.Tracer().Start(withTraceparent(WithCommittedAt(ctx, row.CreatedAt.Time), row.Traceparent), "outbox.relay",
		trace.WithSpanKind(trace.SpanKindProducer),
		trace.WithAttributes(attribute.String("messaging.destination.name", row.Subject), attribute.String("messaging.message.id", id)))
	defer span.End()
	msg := &nats.Msg{Subject: row.Subject, Data: row.Payload, Header: nats.Header{}}
	InjectTrace(ctx, msg.Header)
	if _, err := r.bus.JetStream().PublishMsg(ctx, msg, jetstream.WithMsgID(id)); err != nil {
		span.RecordError(err)
		span.SetStatus(codes.Error, "publish failed")
		return fmt.Errorf("publish %s: %w", id, err)
	}
	return nil
}

func (r *Relay) cleanup(ctx context.Context) {
	now := r.clock.Now()
	if now.Sub(r.lastCleanup) < cleanupInterval {
		return
	}
	r.lastCleanup = now
	// Rows the previous image marked as published instead of deleting.
	q := db.New(r.pool)
	if err := inChunks(func() (int64, error) { return q.DeletePublishedOutbox(ctx, cleanupChunk) }); err != nil && ctx.Err() == nil {
		r.log.WarnContext(ctx, "outbox_cleanup_failed", "error", err.Error())
	}
}

func sleep(ctx context.Context, d time.Duration) {
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
	case <-t.C:
	}
}
