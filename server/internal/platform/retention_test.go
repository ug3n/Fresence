package platform_test

import (
	"context"
	"log/slog"
	"slices"
	"strconv"
	"sync/atomic"
	"testing"
	"time"

	"github.com/nats-io/nats.go/jetstream"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const sweepEvery = 50 * time.Millisecond

func sweeping(r *platform.Relay) { platform.SetInboxCleanup(r, sweepEvery) }

// sweeps waits long enough for several cleanups.
func sweeps() { time.Sleep(10 * sweepEvery) }

func (e *busEnv) count(t *testing.T, query string, args ...any) int {
	t.Helper()
	var n int
	if err := e.pool.QueryRow(t.Context(), query, args...).Scan(&n); err != nil {
		t.Fatal(err)
	}
	return n
}

func (e *busEnv) outboxRows(t *testing.T) int {
	t.Helper()
	return e.count(t, "SELECT count(*) FROM platform.outbox")
}

func (e *busEnv) inboxRows(t *testing.T) int {
	t.Helper()
	return e.count(t, "SELECT count(*) FROM platform.inbox")
}

func (e *busEnv) stream(t *testing.T) jetstream.Stream {
	t.Helper()
	stream, err := e.bus.JetStream().Stream(t.Context(), platform.StreamName)
	if err != nil {
		t.Fatal(err)
	}
	return stream
}

func (e *busEnv) streamState(t *testing.T) jetstream.StreamState {
	t.Helper()
	return e.stream(t).CachedInfo().State
}

func (e *busEnv) configureStream(t *testing.T, change func(*jetstream.StreamConfig)) {
	t.Helper()
	cfg := e.stream(t).CachedInfo().Config
	change(&cfg)
	if _, err := e.bus.JetStream().UpdateStream(t.Context(), cfg); err != nil {
		t.Fatal(err)
	}
}

func numbers(n int) []int64 {
	out := make([]int64, n)
	for i := range out {
		out[i] = int64(i)
	}
	return out
}

func TestHandledEventsLeaveNothingBehind(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, e.consume)
	e.relay(t, sweeping)
	const events = 500
	if err := e.emit(t.Context(), numbers(events)...); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "all events handled", func() bool { return len(e.consumed(t)) == events })
	platformtest.Eventually(t, "no outbox rows, stream messages or inbox rows", func() bool {
		return e.outboxRows(t) == 0 && e.streamState(t).Msgs == 0 && e.inboxRows(t) == 0
	})
}

func TestInboxCleanupRunsWhileTheOutboxStaysBusy(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, e.consume)
	if err := e.emit(t.Context(), 0); err != nil {
		t.Fatal(err)
	}
	first := strconv.Itoa(e.count(t, "SELECT id FROM platform.outbox"))
	var flooding atomic.Bool
	flooding.Store(true)
	defer flooding.Store(false)
	var next atomic.Int64
	e.relay(t, sweeping, func(r *platform.Relay) {
		platform.SetAfterPublish(r, func([]int64) {
			if !flooding.Load() {
				return
			}
			if err := e.emit(t.Context(), next.Add(1)); err != nil && t.Context().Err() == nil {
				t.Error(err)
			}
		})
	})
	platformtest.Eventually(t, "the first event handled", func() bool { return slices.Contains(e.consumed(t), 0) })
	platformtest.Eventually(t, "its inbox row gone under the flood", func() bool {
		return e.count(t, "SELECT count(*) FROM platform.inbox WHERE msg_id = $1", first) == 0
	})
}

func TestLostAckAcrossACleanupDoesNotRunTheHandlerTwice(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	var runs, acks atomic.Int64
	handle := func(ctx context.Context, payload []byte) error {
		runs.Add(1)
		return e.consume(ctx, payload)
	}
	deaf := e.subscribe(t, handle, func(s *platform.Subscribers) {
		platform.SetAck(s, time.Second, func(jetstream.Msg) error { return nil })
	})
	e.relay(t, sweeping)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the event handled", func() bool { return len(e.consumed(t)) == 1 })
	if err := deaf.Stop(t.Context()); err != nil {
		t.Fatal(err)
	}
	sweeps()
	e.subscribe(t, handle, func(s *platform.Subscribers) {
		platform.SetAck(s, time.Second, func(msg jetstream.Msg) error {
			acks.Add(1)
			return msg.Ack()
		})
	})
	platformtest.Eventually(t, "the redelivery", func() bool { return acks.Load() >= 1 })
	if got := e.consumed(t); !slices.Equal(got, []int64{7}) || runs.Load() != 1 {
		t.Fatalf("consumed %v with %d handler runs, want [7] from one run", got, runs.Load())
	}
	platformtest.Eventually(t, "the inbox row gone after the ack", func() bool { return e.inboxRows(t) == 0 })
}

func TestCrashAfterPublishPastTheDuplicateWindowDoesNotRunTheHandlerTwice(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	const window = 100 * time.Millisecond
	e.configureStream(t, func(cfg *jetstream.StreamConfig) { cfg.Duplicates = window })
	var runs atomic.Int64
	handle := func(ctx context.Context, payload []byte) error {
		runs.Add(1)
		return e.consume(ctx, payload)
	}
	subs := e.subscribe(t, handle)
	killed := make(chan struct{})
	first := e.relay(t, sweeping, func(r *platform.Relay) {
		platform.SetAfterPublish(r, func([]int64) {
			platform.KillRelay(r)
			close(killed)
		})
	})
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	<-killed
	if err := first.Stop(t.Context()); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the event handled and acked", func() bool {
		return len(e.consumed(t)) == 1 && e.streamState(t).Msgs == 0
	})
	if err := subs.Stop(t.Context()); err != nil {
		t.Fatal(err)
	}
	time.Sleep(3 * window)

	e.relay(t, sweeping)
	platformtest.Eventually(t, "the row published again as a new message", func() bool {
		return e.outboxRows(t) == 0 && e.streamState(t).Msgs == 1
	})
	sweeps()
	e.subscribe(t, handle)
	platformtest.Eventually(t, "the repeat acked", func() bool { return e.streamState(t).Msgs == 0 })
	if got := e.consumed(t); !slices.Equal(got, []int64{7}) || runs.Load() != 1 {
		t.Fatalf("consumed %v with %d handler runs, want [7] from one run", got, runs.Load())
	}
}

func TestFullStreamLosesNothingAndRecovers(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.configureStream(t, func(cfg *jetstream.StreamConfig) { cfg.MaxBytes = 4 << 10 })
	var down atomic.Bool
	down.Store(true)
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		if down.Load() {
			return errUseCase
		}
		return e.consume(ctx, payload)
	}, retryEvery(100*time.Millisecond, time.Hour))
	logs := &platformtest.Logs{}
	e.relay(t, func(r *platform.Relay) { platform.SetRelayLog(r, slog.New(slog.NewJSONHandler(logs, nil))) })
	const events = 150
	if err := e.emit(t.Context(), numbers(events)...); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the stream to refuse a publish", func() bool { return len(logs.Lines("outbox_publish_refused")) > 0 })
	settle()
	held, waiting := int(e.streamState(t).Msgs), e.outboxRows(t)
	if waiting == 0 || held+waiting != events {
		t.Fatalf("stream holds %d and outbox %d, want %d in all with some waiting", held, waiting, events)
	}

	down.Store(false)
	platformtest.Eventually(t, "every event once", func() bool { return slices.Equal(e.consumed(t), numbers(events)) })
	platformtest.Eventually(t, "an empty outbox", func() bool { return e.outboxRows(t) == 0 })
}

func TestInboxCleanupRunsWhileTheStreamIsFull(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.configureStream(t, func(cfg *jetstream.StreamConfig) { cfg.MaxBytes = 4 << 10 })
	e.subscribe(t, e.consume)
	// Made after the start, which deletes consumers nobody uses. It never pulls, so the stream keeps all.
	if _, err := e.bus.JetStream().CreateOrUpdateConsumer(t.Context(), platform.StreamName, jetstream.ConsumerConfig{
		Durable: "stuck", AckPolicy: jetstream.AckExplicitPolicy,
	}); err != nil {
		t.Fatal(err)
	}
	logs := &platformtest.Logs{}
	e.relay(t, sweeping, func(r *platform.Relay) { platform.SetRelayLog(r, slog.New(slog.NewJSONHandler(logs, nil))) })
	if err := e.emit(t.Context(), 0); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the cleanup of the lead to run", func() bool {
		return len(e.consumed(t)) == 1 && e.inboxRows(t) == 0
	})
	if err := e.emit(t.Context(), numbers(150)[1:]...); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the stream to refuse a publish", func() bool { return len(logs.Lines("outbox_publish_refused")) > 0 })
	platformtest.Eventually(t, "no inbox rows while the outbox still waits", func() bool {
		return len(e.consumed(t)) > 1 && e.inboxRows(t) == 0 && e.outboxRows(t) > 0
	})
}

func TestFailingCleanupDoesNotEndTheLead(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	for _, statement := range []string{
		`CREATE FUNCTION refuse() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'refused'; END $$`,
		`CREATE TRIGGER refuse BEFORE DELETE ON platform.inbox FOR EACH STATEMENT EXECUTE FUNCTION refuse()`,
		`CREATE TRIGGER refuse BEFORE DELETE ON platform.outbox FOR EACH ROW WHEN (OLD.published_at IS NOT NULL) EXECUTE FUNCTION refuse()`,
		`INSERT INTO platform.outbox (subject, payload, traceparent, created_at, published_at) VALUES ('events.test.old', '', '', now(), now())`,
	} {
		if _, err := e.pool.Exec(t.Context(), statement); err != nil {
			t.Fatal(err)
		}
	}
	e.subscribe(t, e.consume)
	logs := &platformtest.Logs{}
	e.relay(t, sweeping, func(r *platform.Relay) { platform.SetRelayLog(r, slog.New(slog.NewJSONHandler(logs, nil))) })
	if err := e.emit(t.Context(), 1); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "both cleanups to fail", func() bool {
		return len(logs.Lines("outbox_cleanup_failed")) > 0 && len(logs.Lines("inbox_cleanup_failed")) > 0
	})
	if err := e.emit(t.Context(), 2); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "both events", func() bool { return slices.Equal(e.consumed(t), []int64{1, 2}) })
	if ended := logs.Lines("outbox_relay_failed"); len(ended) != 0 {
		t.Fatalf("the lead ended: %v", ended)
	}
}

func TestConsumerNobodyUsesIsDeletedOnStart(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	made := map[string]jetstream.Consumer{}
	for _, name := range []string{"renamed", "pulled"} {
		consumer, err := e.bus.JetStream().CreateOrUpdateConsumer(t.Context(), platform.StreamName, jetstream.ConsumerConfig{
			Durable: name, AckPolicy: jetstream.AckExplicitPolicy,
		})
		if err != nil {
			t.Fatal(err)
		}
		made[name] = consumer
	}
	// A replica of a newer image pulls from a consumer this one does not know.
	consume, err := made["pulled"].Consume(func(jetstream.Msg) {})
	if err != nil {
		t.Fatal(err)
	}
	defer consume.Stop()
	platformtest.Eventually(t, "the waiting pull", func() bool {
		info, err := made["pulled"].Info(t.Context())
		return err == nil && info.NumWaiting > 0
	})

	e.subscribe(t, e.consume)

	lister := e.stream(t).ConsumerNames(t.Context())
	var names []string
	for name := range lister.Name() {
		names = append(names, name)
	}
	if err := lister.Err(); err != nil {
		t.Fatal(err)
	}
	slices.Sort(names)
	if !slices.Equal(names, []string{"pulled", "test"}) {
		t.Fatalf("consumers %v, want [pulled test]", names)
	}
}

func TestFirstStartDeliversWaitingRowsToEverySubscriber(t *testing.T) {
	t.Parallel()
	e := &busEnv{outbox: platform.NewOutbox(wallClock{})}
	deps := platformtest.NewDeps(t)
	e.pool = newPool(t, deps.DSN)
	e.tx = platform.NewTxManager(e.pool)
	scratchTable(t, e.pool)
	// Enough of them that the relay, started first, publishes before the last consumer exists.
	const subscribers, events = 100, 3
	if err := e.emit(t.Context(), numbers(events)...); err != nil {
		t.Fatal(err)
	}
	var handled atomic.Int64
	atFirstPublish := make(chan int, 1)
	modules := []fx.Option{fx.Invoke(func(r *platform.Relay, bus *platform.Bus) {
		platform.SetAfterPublish(r, func([]int64) {
			var consumers int
			if stream, err := bus.JetStream().Stream(t.Context(), platform.StreamName); err == nil {
				consumers = stream.CachedInfo().State.Consumers
			}
			select {
			case atFirstPublish <- consumers:
			default:
			}
		})
	})}
	for i := range subscribers {
		modules = append(modules, platform.ProvideSubscriber(func() platform.Subscription {
			return platform.Subscription{Name: "sub" + strconv.Itoa(i), Subject: testSubject, Handle: func(context.Context, []byte) error {
				handled.Add(1)
				return nil
			}}
		}))
	}
	if _, err := platformtest.Start(t, deps, modules...); err != nil {
		t.Fatal(err)
	}
	select {
	case got := <-atFirstPublish:
		if got != subscribers {
			t.Fatalf("%d consumers at the first publish, want %d", got, subscribers)
		}
	case <-time.After(15 * time.Second):
		t.Fatal("nothing published")
	}
	platformtest.Eventually(t, "every subscriber to get every event", func() bool { return handled.Load() == subscribers*events })
}
