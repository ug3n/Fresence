package platform_test

import (
	"context"
	"errors"
	"log/slog"
	"slices"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/nats-io/nats.go/jetstream"
	"github.com/prometheus/client_golang/prometheus"
	tracenoop "go.opentelemetry.io/otel/trace/noop"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/wrapperspb"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const testSubject = "events.test.created"

type wallClock struct{}

func (wallClock) Now() time.Time { return time.Now() }

type busEnv struct {
	pool    *pgxpool.Pool
	cfg     platform.Config
	bus     *platform.Bus
	tx      platform.TxManager
	outbox  platform.Outbox
	metrics *prometheus.Registry
}

func newBusEnv(t *testing.T) *busEnv {
	t.Helper()
	dsn, n := platformtest.Postgres(t), platformtest.NATS(t)
	e := &busEnv{pool: newPool(t, dsn), cfg: platform.Config{DSN: dsn, NATSURL: n.URL()}, outbox: platform.NewOutbox(wallClock{})}
	e.tx = platform.NewTxManager(e.pool)
	e.bus = startBus(t, e.cfg)
	scratchTable(t, e.pool)
	return e
}

func startBus(t *testing.T, cfg platform.Config) *platform.Bus {
	t.Helper()
	bus := platform.NewBus(cfg, slog.New(slog.DiscardHandler), tracenoop.NewTracerProvider())
	if err := bus.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = bus.Stop(context.Background()) })
	return bus
}

func (e *busEnv) relay(t *testing.T, configure ...func(*platform.Relay)) *platform.Relay {
	t.Helper()
	r := platform.NewRelay(e.pool, e.bus, slog.New(slog.DiscardHandler), wallClock{})
	for _, c := range configure {
		c(r)
	}
	if err := r.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = r.Stop(context.Background()) })
	return r
}

// emit is a use case: a business row and its event in one transaction.
func (e *busEnv) emit(ctx context.Context, values ...int64) error {
	return e.tx.InTx(ctx, func(ctx context.Context) error {
		for _, v := range values {
			if err := insert(ctx, e.pool, int(v)); err != nil {
				return err
			}
			if err := e.outbox.Add(ctx, testSubject, wrapperspb.Int64(v)); err != nil {
				return err
			}
		}
		return nil
	})
}

func streamValues(t *testing.T, bus *platform.Bus) []int64 {
	t.Helper()
	stream, err := bus.JetStream().Stream(t.Context(), platform.StreamName)
	if err != nil {
		t.Fatal(err)
	}
	info, err := stream.Info(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	var out []int64
	for seq := info.State.FirstSeq; seq <= info.State.LastSeq && info.State.Msgs > 0; seq++ {
		msg, err := stream.GetMsg(t.Context(), seq)
		if err != nil {
			t.Fatal(err)
		}
		v := &wrapperspb.Int64Value{}
		if err := proto.Unmarshal(msg.Data, v); err != nil {
			t.Fatal(err)
		}
		out = append(out, v.GetValue())
	}
	return out
}

// hold keeps every event on the stream: it drops a message that no consumer exists for.
func (e *busEnv) hold(t *testing.T) {
	t.Helper()
	if _, err := e.bus.JetStream().CreateOrUpdateConsumer(t.Context(), platform.StreamName, jetstream.ConsumerConfig{
		Durable: "hold", AckPolicy: jetstream.AckExplicitPolicy,
	}); err != nil {
		t.Fatal(err)
	}
}

// settle waits long enough for a relay that would publish more to have done so.
func settle() { time.Sleep(300 * time.Millisecond) }

func TestStreamSurvivesRestart(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	e.hold(t)
	if _, err := e.bus.JetStream().Publish(t.Context(), testSubject, mustMarshal(t, 1)); err != nil {
		t.Fatal(err)
	}
	if err := e.bus.Stop(t.Context()); err != nil {
		t.Fatal(err)
	}
	restarted := startBus(t, e.cfg)
	if got := streamValues(t, restarted); !slices.Equal(got, []int64{1}) {
		t.Fatalf("stream after restart holds %v, want [1]", got)
	}
}

func mustMarshal(t *testing.T, v int64) []byte {
	t.Helper()
	data, err := proto.Marshal(wrapperspb.Int64(v))
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func TestOutboxAddNeedsTransaction(t *testing.T) {
	t.Parallel()
	err := platform.NewOutbox(wallClock{}).Add(t.Context(), testSubject, wrapperspb.Int64(1))
	if !errors.Is(err, platform.ErrNoTx) {
		t.Fatalf("got %v, want ErrNoTx", err)
	}
}

func TestOutboxRefusesEventTheBusCannotCarry(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	err := e.tx.InTx(t.Context(), func(ctx context.Context) error {
		return e.outbox.Add(ctx, testSubject, wrapperspb.Bytes(make([]byte, platform.MaxEventBytes+1)))
	})
	if !errors.Is(err, platform.ErrEventTooLarge) {
		t.Fatalf("got %v, want ErrEventTooLarge", err)
	}
	var rows int
	if err := e.pool.QueryRow(t.Context(), "SELECT count(*) FROM platform.outbox WHERE subject = $1", testSubject).Scan(&rows); err != nil {
		t.Fatal(err)
	}
	if rows != 0 {
		t.Fatalf("outbox has %d rows, want 0", rows)
	}
}

func TestOutboxAddInsertsAndNotifiesOnCommit(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	listener, err := e.pool.Acquire(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Release()
	if _, err := listener.Exec(t.Context(), "LISTEN outbox"); err != nil {
		t.Fatal(err)
	}
	if err := e.emit(t.Context(), 1); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	if _, err := listener.Conn().WaitForNotification(ctx); err != nil {
		t.Fatalf("no outbox notification after commit: %v", err)
	}
	var rows int
	if err := e.pool.QueryRow(t.Context(), "SELECT count(*) FROM platform.outbox WHERE subject = $1", testSubject).Scan(&rows); err != nil {
		t.Fatal(err)
	}
	if rows != 1 {
		t.Fatalf("outbox has %d rows, want 1", rows)
	}
}

func TestRelayPublishesOnlyCommitted(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	e.hold(t)
	e.relay(t)
	err := e.tx.InTx(t.Context(), func(ctx context.Context) error {
		if err := e.outbox.Add(ctx, testSubject, wrapperspb.Int64(1)); err != nil {
			return err
		}
		return errUseCase
	})
	if !errors.Is(err, errUseCase) {
		t.Fatal(err)
	}
	if err := e.emit(t.Context(), 2); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the committed event", func() bool { return len(streamValues(t, e.bus)) > 0 })
	settle()
	if got := streamValues(t, e.bus); !slices.Equal(got, []int64{2}) {
		t.Fatalf("stream holds %v, want only the committed [2] once", got)
	}
}

func TestRelayKilledBetweenAckAndDeleteLeavesNoDuplicate(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	e.hold(t)
	first := e.relay(t)
	killed := make(chan struct{})
	platform.SetAfterPublish(first, func([]int64) {
		platform.KillRelay(first)
		close(killed)
	})
	if err := e.emit(t.Context(), 1, 2); err != nil {
		t.Fatal(err)
	}
	<-killed
	if err := first.Stop(t.Context()); err != nil {
		t.Fatal(err)
	}
	var kept int
	if err := e.pool.QueryRow(t.Context(), "SELECT count(*) FROM platform.outbox").Scan(&kept); err != nil {
		t.Fatal(err)
	}
	if kept != 2 {
		t.Fatalf("%d rows left after the kill, want 2", kept)
	}

	e.relay(t)
	platformtest.Eventually(t, "the replacement relay to delete the rows", func() bool {
		var left int
		_ = e.pool.QueryRow(t.Context(), "SELECT count(*) FROM platform.outbox").Scan(&left)
		return left == 0
	})
	if got := streamValues(t, e.bus); !slices.Equal(got, []int64{1, 2}) {
		t.Fatalf("stream holds %v, want [1 2] without repeats", got)
	}
}

func TestRelayKeepsOrderAcrossBatches(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	e.hold(t)
	var want []int64
	for v := range int64(250) {
		want = append(want, v)
	}
	if err := e.emit(t.Context(), want[:120]...); err != nil {
		t.Fatal(err)
	}
	if err := e.emit(t.Context(), want[120:]...); err != nil {
		t.Fatal(err)
	}
	e.relay(t)
	platformtest.Eventually(t, "all events", func() bool { return len(streamValues(t, e.bus)) >= len(want) })
	if got := streamValues(t, e.bus); !slices.Equal(got, want) {
		t.Fatalf("stream order %v, want %v", got, want)
	}
}

func TestOnlyOneRelayPublishes(t *testing.T) {
	t.Parallel()
	e := newBusEnv(t)
	e.hold(t)
	var counts [2]atomic.Int64
	for i := range counts {
		r := e.relay(t)
		platform.SetAfterPublish(r, func(ids []int64) { counts[i].Add(int64(len(ids))) })
	}
	for v := range int64(20) {
		if err := e.emit(t.Context(), v); err != nil {
			t.Fatal(err)
		}
	}
	platformtest.Eventually(t, "all events", func() bool { return len(streamValues(t, e.bus)) >= 20 })
	settle()
	a, b := counts[0].Load(), counts[1].Load()
	if a+b != 20 || a != 0 && b != 0 {
		t.Fatalf("relays published %d and %d, want all 20 from one", a, b)
	}
}

func (e *busEnv) subscribe(t *testing.T, handle func(ctx context.Context, payload []byte) error, configure ...func(*platform.Subscribers)) *platform.Subscribers {
	t.Helper()
	e.metrics = prometheus.NewRegistry()
	subs := platform.NewSubscribers([]platform.Subscription{{Name: "test", Subject: testSubject, Handle: handle}},
		e.bus, e.pool, e.tx, slog.New(slog.DiscardHandler), e.metrics)
	for _, c := range configure {
		c(subs)
	}
	if err := subs.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = subs.Stop(context.Background()) })
	return subs
}

// consume is a handler writing its side effect into consumed.
func (e *busEnv) consume(ctx context.Context, payload []byte) error {
	v := &wrapperspb.Int64Value{}
	if err := proto.Unmarshal(payload, v); err != nil {
		return err
	}
	_, err := platform.Querier(ctx, e.pool).Exec(ctx, "INSERT INTO consumed VALUES ($1)", v.GetValue())
	return err
}

func (e *busEnv) consumed(t *testing.T) []int64 {
	t.Helper()
	rows, err := e.pool.Query(t.Context(), "SELECT v FROM consumed ORDER BY v")
	if err != nil {
		t.Fatal(err)
	}
	var out []int64
	for rows.Next() {
		var v int64
		if err := rows.Scan(&v); err != nil {
			t.Fatal(err)
		}
		out = append(out, v)
	}
	return out
}

func newSubscriberEnv(t *testing.T) *busEnv {
	t.Helper()
	e := newBusEnv(t)
	if _, err := e.pool.Exec(t.Context(), "CREATE TABLE consumed (v bigint)"); err != nil {
		t.Fatal(err)
	}
	return e
}

func TestHandlerFailingTwiceWritesOnce(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	var attempts atomic.Int64
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		if err := e.consume(ctx, payload); err != nil {
			return err
		}
		if attempts.Add(1) <= 2 {
			return errUseCase
		}
		return nil
	})
	e.relay(t)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the third attempt", func() bool { return attempts.Load() >= 3 })
	settle()
	if got := e.consumed(t); !slices.Equal(got, []int64{7}) || attempts.Load() != 3 {
		t.Fatalf("consumed %v after %d attempts, want [7] after 3", got, attempts.Load())
	}
}

func TestRedeliveryDoesNotRerunHandler(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	var runs, acks atomic.Int64
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		runs.Add(1)
		return e.consume(ctx, payload)
	}, func(s *platform.Subscribers) {
		platform.SetAck(s, 300*time.Millisecond, func(msg jetstream.Msg) error {
			if acks.Add(1) == 1 {
				return nil
			}
			return msg.Ack()
		})
	})
	e.relay(t)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the redelivery", func() bool { return acks.Load() >= 2 })
	if got := e.consumed(t); !slices.Equal(got, []int64{7}) || runs.Load() != 1 {
		t.Fatalf("consumed %v with %d handler runs, want [7] from one run", got, runs.Load())
	}
}
