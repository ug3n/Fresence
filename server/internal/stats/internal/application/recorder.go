package application

import (
	"context"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/prometheus/client_golang/prometheus"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
)

const (
	defaultQueueSize = 1024
	writeTimeout     = 5 * time.Second
	droppedLogEvery  = time.Minute

	reasonWriteFailed = "write_failed"
	reasonDropped     = "dropped"
	reasonAbandoned   = "abandoned"
)

type ActivityStore interface {
	// AddActivity records the activity unless the account was erased; erasure and insert exclude each other.
	AddActivity(ctx context.Context, account []byte, day time.Time, kind domain.Kind) error
	// DeleteActivityOf erases the account: its activity goes, the computed aggregates it touched are frozen and
	// later activity of the account is refused until the rollup prunes the erasure mark.
	DeleteActivityOf(ctx context.Context, account []byte, at time.Time) error
}

// RecorderSettings tunes the recorder; the zero value is the production setting.
type RecorderSettings struct {
	QueueSize int
}

type activityKey struct {
	account string
	kind    domain.Kind
	day     time.Time
}

// Recorder writes at most one row per account, day and kind. Each replica remembers the keys it wrote recently,
// so a busy account costs one insert per kind per day per replica; the primary key settles the rest.
// Record never waits for the database: a full queue drops the write, counts it and logs it at most once a minute.
type Recorder struct {
	store    ActivityStore
	clock    platform.Clock
	log      *slog.Logger
	failures *prometheus.CounterVec

	queue  chan activityKey
	done   sync.WaitGroup
	cancel context.CancelFunc

	mu            sync.Mutex
	today         time.Time
	written       map[activityKey]struct{}
	closed        bool
	dropped       int
	droppedLogged time.Time
}

func NewRecorder(registry *prometheus.Registry, store ActivityStore, clock platform.Clock, log *slog.Logger, settings RecorderSettings) *Recorder {
	if settings.QueueSize <= 0 {
		settings.QueueSize = defaultQueueSize
	}
	r := &Recorder{
		store: store, clock: clock, log: log,
		failures: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "fresence_activity_failures_total", Help: "Activity rows not recorded, by reason.",
		}, []string{"reason"}),
		queue:   make(chan activityKey, settings.QueueSize),
		written: map[activityKey]struct{}{},
	}
	registry.MustRegister(r.failures)
	r.failures.WithLabelValues(reasonWriteFailed)
	r.failures.WithLabelValues(reasonDropped)
	r.failures.WithLabelValues(reasonAbandoned)
	return r
}

// Record notes activity happening now.
func (r *Recorder) Record(account []byte, kind domain.Kind) {
	r.RecordAt(account, kind, time.Time{})
}

// RecordAt notes activity of the UTC day of at; a zero at is now. An event handled late belongs to the day it
// was committed on.
func (r *Recorder) RecordAt(account []byte, kind domain.Kind, at time.Time) {
	now := r.clock.Now()
	if at.IsZero() {
		at = now
	}
	key := activityKey{account: string(account), kind: kind, day: domain.DayOf(at)}
	if dropped := r.enqueue(key, now); dropped > 0 {
		r.log.Warn("stats_activity_dropped", "dropped", dropped)
	}
}

// enqueue returns how many writes to report as dropped, zero when the drop log is rate limited or nothing dropped.
func (r *Recorder) enqueue(key activityKey, now time.Time) int {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.closed {
		return 0
	}
	if today := domain.DayOf(now); !today.Equal(r.today) {
		r.today = today
		for k := range r.written {
			if k.day.Before(today.AddDate(0, 0, -1)) {
				delete(r.written, k)
			}
		}
	}
	if _, ok := r.written[key]; ok {
		return 0
	}
	select {
	case r.queue <- key:
		r.written[key] = struct{}{}
		return 0
	default:
	}
	r.failures.WithLabelValues(reasonDropped).Inc()
	r.dropped++
	if now.Sub(r.droppedLogged) < droppedLogEvery {
		return 0
	}
	report := r.dropped
	r.dropped, r.droppedLogged = 0, now
	return report
}

// Forget erases the activity of an erased account in the transaction of ctx.
func (r *Recorder) Forget(ctx context.Context, account []byte) error {
	if err := r.store.DeleteActivityOf(ctx, account, r.clock.Now()); err != nil {
		return fmt.Errorf("delete activity: %w", err)
	}
	return nil
}

func (r *Recorder) Start(ctx context.Context) error {
	ctx, r.cancel = context.WithCancel(context.WithoutCancel(ctx))
	r.done.Go(func() {
		abandoned := 0
		for key := range r.queue {
			if !r.write(ctx, key) {
				abandoned++
			}
		}
		if abandoned > 0 {
			r.failures.WithLabelValues(reasonAbandoned).Add(float64(abandoned))
			r.log.WarnContext(ctx, "stats_activity_abandoned", "abandoned", abandoned)
		}
	})
	return nil
}

// Stop drains the queue until ctx ends, then abandons what is left and counts it.
func (r *Recorder) Stop(ctx context.Context) error {
	r.mu.Lock()
	if !r.closed {
		r.closed = true
		close(r.queue)
	}
	r.mu.Unlock()
	finished := make(chan struct{})
	go func() {
		r.done.Wait()
		close(finished)
	}()
	select {
	case <-finished:
	case <-ctx.Done():
		if r.cancel != nil {
			r.cancel()
		}
		<-finished
	}
	return nil
}

// write reports false when the shutdown cancelled it, so the entry was abandoned.
func (r *Recorder) write(ctx context.Context, key activityKey) bool {
	if ctx.Err() != nil {
		return false
	}
	wctx, cancel := context.WithTimeout(ctx, writeTimeout)
	defer cancel()
	err := r.store.AddActivity(wctx, []byte(key.account), key.day, key.kind)
	if err == nil {
		return true
	}
	if ctx.Err() != nil {
		return false
	}
	r.failures.WithLabelValues(reasonWriteFailed).Inc()
	r.log.WarnContext(ctx, "stats_activity_write_failed", "kind", string(key.kind), "error", err.Error())
	r.mu.Lock()
	defer r.mu.Unlock()
	delete(r.written, key)
	return true
}
