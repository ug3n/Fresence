package platform_test

import (
	"context"
	"slices"
	"sync/atomic"
	"testing"
	"time"

	"github.com/nats-io/nats.go/jetstream"
	dto "github.com/prometheus/client_model/go"
	"google.golang.org/protobuf/types/known/wrapperspb"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func retryEvery(delay, retention time.Duration) func(*platform.Subscribers) {
	return func(s *platform.Subscribers) { platform.SetRetry(s, delay, delay, retention) }
}

func (e *busEnv) counter(t *testing.T, name string) float64 {
	t.Helper()
	return e.metric(t, name).GetCounter().GetValue()
}

// metric is the series of the only consumer of the test.
func (e *busEnv) metric(t *testing.T, name string) *dto.Metric {
	t.Helper()
	families, err := e.metrics.Gather()
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range families {
		if f.GetName() == name {
			m := f.GetMetric()[0]
			if labels := m.GetLabel(); len(labels) != 1 || labels[0].GetName() != "consumer" || labels[0].GetValue() != "test" {
				t.Fatalf("%s has labels %v, want consumer=test", name, labels)
			}
			return m
		}
	}
	t.Fatalf("no metric %s", name)
	return nil
}

func TestConsumerMetricsCountHandledDeliveriesAndEmptyTheBacklog(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, e.consume)
	if handled := e.counter(t, "fresence_bus_handled_total"); handled != 0 {
		t.Fatalf("%v handled before any event", handled)
	}
	e.relay(t)
	if err := e.emit(t.Context(), 1, 2, 3); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "three handled and no backlog", func() bool {
		return e.counter(t, "fresence_bus_handled_total") == 3 && e.metric(t, "fresence_bus_backlog").GetGauge().GetValue() == 0
	})
	if timed := e.metric(t, "fresence_bus_handle_seconds").GetHistogram().GetSampleCount(); timed != 3 {
		t.Fatalf("%d timed deliveries, want 3", timed)
	}
}

func TestConsumerBacklogHoldsTheEventsWaitingForARetry(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, func(context.Context, []byte) error { return errUseCase }, retryEvery(time.Hour, 24*time.Hour))
	e.relay(t)
	if err := e.emit(t.Context(), 1, 2); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "two failed events in the backlog", func() bool {
		return e.counter(t, "fresence_bus_retries_total") == 2 && e.metric(t, "fresence_bus_backlog").GetGauge().GetValue() == 2
	})
}

func TestConsumerMetricsCountDeadEvents(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, func(context.Context, []byte) error { return errUseCase }, retryEvery(time.Hour, time.Minute))
	e.relay(t)
	if err := e.emit(t.Context(), 1); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "one dead event", func() bool {
		return e.counter(t, "fresence_bus_dead_total") == 1 && e.metric(t, "fresence_bus_backlog").GetGauge().GetValue() == 0
	})
}

func TestEventIsNotLostWhenAnOutageOutlastsTheRetries(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	const failures = 25
	var attempts atomic.Int64
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		if attempts.Add(1) <= failures {
			return errUseCase
		}
		return e.consume(ctx, payload)
	}, retryEvery(10*time.Millisecond, time.Hour))
	e.relay(t)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the event after the outage", func() bool { return len(e.consumed(t)) == 1 })
	if retries, dead := e.counter(t, "fresence_bus_retries_total"), e.counter(t, "fresence_bus_dead_total"); retries != failures || dead != 0 {
		t.Fatalf("%v retries and %v dead events, want %d and 0", retries, dead, failures)
	}
}

func TestFailingEventsDoNotHoldBackTheOthers(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	moreThanTheDefaultPendingLimit := make([]int64, 1001)
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		if len(payload) == 0 {
			return errUseCase
		}
		return e.consume(ctx, payload)
	}, retryEvery(time.Hour, 24*time.Hour))
	e.relay(t)
	if err := e.emit(t.Context(), append(moreThanTheDefaultPendingLimit, 7)...); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the event behind the failing ones", func() bool { return slices.Equal(e.consumed(t), []int64{7}) })
}

func TestPanickingHandlerRetriesTheEventAndKeepsServing(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	var attempts atomic.Int64
	e.subscribe(t, func(ctx context.Context, payload []byte) error {
		if attempts.Add(1) == 1 {
			panic("broken handler")
		}
		return e.consume(ctx, payload)
	}, retryEvery(10*time.Millisecond, time.Hour))
	e.relay(t)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the retry after the panic", func() bool { return len(e.consumed(t)) == 1 })
}

func TestUndecodableEventIsDroppedAtOnce(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	e.subscribe(t, platform.HandleEvent(func(context.Context, *wrapperspb.Int64Value) error { return nil }))
	if _, err := e.bus.JetStream().Publish(t.Context(), testSubject, []byte{0xff}); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the dead event", func() bool { return e.counter(t, "fresence_bus_dead_total") == 1 })
	settle()
	if retries := e.counter(t, "fresence_bus_retries_total"); retries != 0 {
		t.Fatalf("%v retries of an event that can never decode, want 0", retries)
	}
}

func TestEventTheStreamIsAboutToDropIsReportedDead(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	var attempts atomic.Int64
	e.subscribe(t, func(context.Context, []byte) error {
		attempts.Add(1)
		return errUseCase
	}, retryEvery(50*time.Millisecond, 500*time.Millisecond))
	e.relay(t)
	if err := e.emit(t.Context(), 7); err != nil {
		t.Fatal(err)
	}
	platformtest.Eventually(t, "the dead event", func() bool { return e.counter(t, "fresence_bus_dead_total") == 1 })
	last := attempts.Load()
	settle()
	if attempts.Load() != last || last < 2 {
		t.Fatalf("%d attempts and then %d, want several and no more after the event is dead", last, attempts.Load())
	}
}

func TestConsumerWithADeliveryLimitLosesItOnStart(t *testing.T) {
	t.Parallel()
	e := newSubscriberEnv(t)
	if _, err := e.bus.JetStream().CreateOrUpdateConsumer(t.Context(), platform.StreamName, jetstream.ConsumerConfig{
		Durable: "test", FilterSubject: testSubject, AckPolicy: jetstream.AckExplicitPolicy, MaxDeliver: 10, AckWait: 30 * time.Second,
	}); err != nil {
		t.Fatal(err)
	}
	e.subscribe(t, e.consume)
	consumer, err := e.bus.JetStream().Consumer(t.Context(), platform.StreamName, "test")
	if err != nil {
		t.Fatal(err)
	}
	if got := consumer.CachedInfo().Config; got.MaxDeliver != -1 || got.MaxAckPending != -1 {
		t.Fatalf("MaxDeliver %d and MaxAckPending %d, want both unlimited", got.MaxDeliver, got.MaxAckPending)
	}
}
