package platform

import (
	"context"
	"fmt"
	"time"

	"github.com/jackc/pgx/v5/pgtype"

	"github.com/ug3n/Fresence/server/internal/platform/internal/db"
)

const (
	inboxCleanupEvery = 10 * time.Minute
	cleanupChunk      = 5000
)

// inboxMark: every inbox row handled before at belongs to a message at or below seq.
type inboxMark struct {
	at  pgtype.Timestamptz
	seq uint64
}

func (r *Relay) cleanInbox(ctx context.Context) {
	marks := map[string]inboxMark{}
	tick := time.NewTicker(r.inboxEvery)
	defer tick.Stop()
	for {
		if err := r.sweepInbox(ctx, marks); err != nil && ctx.Err() == nil {
			r.log.WarnContext(ctx, "inbox_cleanup_failed", "error", err.Error())
		}
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// sweepInbox drops the rows of a consumer only once it acked every message they can belong to: a lost ack
// brings the message back, and without the row its handler runs twice.
func (r *Relay) sweepInbox(ctx context.Context, marks map[string]inboxMark) error {
	q := db.New(r.pool)
	// The clock that stamps handled_at, read before the sequence.
	now, err := q.DatabaseNow(ctx)
	if err != nil {
		return fmt.Errorf("database time: %w", err)
	}
	stream, err := r.bus.JetStream().Stream(ctx, StreamName)
	if err != nil {
		return fmt.Errorf("stream %s: %w", StreamName, err)
	}
	next := inboxMark{at: now, seq: stream.CachedInfo().State.LastSeq}
	consumers := stream.ListConsumers(ctx)
	for info := range consumers.Info() {
		mark, marked := marks[info.Name]
		if marked && info.AckFloor.Stream < mark.seq && (info.NumPending > 0 || info.NumAckPending > 0) {
			continue
		}
		if marked {
			err = inChunks(func() (int64, error) {
				return q.DeleteHandledInbox(ctx, db.DeleteHandledInboxParams{Consumer: info.Name, Before: mark.at, Chunk: cleanupChunk})
			})
			if err != nil {
				r.log.WarnContext(ctx, "inbox_cleanup_failed", "consumer", info.Name, "error", err.Error())
				continue
			}
		}
		marks[info.Name] = next
	}
	if err := consumers.Err(); err != nil {
		return fmt.Errorf("list consumers: %w", err)
	}
	// Whatever such a row belongs to, the stream has dropped it by age.
	expired := pgtype.Timestamptz{Time: now.Time.Add(-eventRetention), Valid: true}
	err = inChunks(func() (int64, error) {
		return q.DeleteExpiredInbox(ctx, db.DeleteExpiredInboxParams{Before: expired, Chunk: cleanupChunk})
	})
	if err != nil {
		return fmt.Errorf("expired inbox: %w", err)
	}
	return nil
}

// inChunks repeats a delete of at most cleanupChunk rows until it finds no more.
func inChunks(remove func() (int64, error)) error {
	for {
		n, err := remove()
		if err != nil || n < cleanupChunk {
			return err
		}
	}
}
