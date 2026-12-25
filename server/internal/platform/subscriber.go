package platform

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"runtime/debug"
	"slices"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/nats-io/nats.go/jetstream"
	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/otel/attribute"
	"go.opentelemetry.io/otel/codes"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	"github.com/ug3n/Fresence/server/internal/platform/internal/db"
)

const (
	firstRetry = 100 * time.Millisecond
	maxRetry   = 5 * time.Minute
	ackWait    = 30 * time.Second
	noLimit    = -1
)

var (
	errUndecodable  = errors.New("decode event")
	errHandlerPanic = errors.New("handler panic")
)

// Subscription is a durable consumer: Handle runs in a transaction, at most once per event.
type Subscription struct {
	Name    string
	Subject string
	Handle  func(ctx context.Context, payload []byte) error
}

// HandleEvent decodes the payload as the proto message T and passes it to apply.
func HandleEvent[T any, P interface {
	*T
	proto.Message
}](apply func(ctx context.Context, event P) error) func(ctx context.Context, payload []byte) error {
	return func(ctx context.Context, payload []byte) error {
		event := P(new(T))
		if err := proto.Unmarshal(payload, event); err != nil {
			return fmt.Errorf("%w: %w", errUndecodable, err)
		}
		return apply(ctx, event)
	}
}

func ProvideSubscriber(constructor any) fx.Option {
	return fx.Provide(fx.Annotate(constructor, fx.ResultTags(`group:"subscribers"`)))
}

// AccountHook is a context that must see an account appear or go as soon as the link that does it commits, so
// identity runs it in that transaction; provide it in the "account_hooks" group.
type AccountHook interface {
	AccountCreated(ctx context.Context, account []byte) error
	AccountGone(ctx context.Context, account []byte) error
}

type Subscribers struct {
	subs     []Subscription
	bus      *Bus
	pool     *pgxpool.Pool
	tx       TxManager
	log      *slog.Logger
	consumes []jetstream.ConsumeContext
	metrics  consumerMetrics
	registry *prometheus.Registry

	ackWait    time.Duration
	ack        func(jetstream.Msg) error
	firstRetry time.Duration
	maxRetry   time.Duration
	retention  time.Duration
}

func NewSubscribers(subs []Subscription, bus *Bus, pool *pgxpool.Pool, tx TxManager, log *slog.Logger, registry *prometheus.Registry) *Subscribers {
	s := &Subscribers{
		subs: subs, bus: bus, pool: pool, tx: tx, log: log,
		metrics: newConsumerMetrics(registry, subs), registry: registry,
		ackWait: ackWait, ack: jetstream.Msg.Ack,
		firstRetry: firstRetry, maxRetry: maxRetry, retention: eventRetention,
	}
	return s
}

// Start creates the consumers without a delivery or pending limit: a limit of the first drops events during an
// outage, and failing events under a limit of the second stop the delivery of all others.
func (s *Subscribers) Start(ctx context.Context) error {
	handlerCtx := context.WithoutCancel(ctx)
	for _, sub := range s.subs {
		consumer, err := s.bus.JetStream().CreateOrUpdateConsumer(ctx, StreamName, jetstream.ConsumerConfig{
			Durable:       sub.Name,
			FilterSubject: sub.Subject,
			AckPolicy:     jetstream.AckExplicitPolicy,
			DeliverPolicy: jetstream.DeliverAllPolicy,
			MaxDeliver:    noLimit,
			MaxAckPending: noLimit,
			AckWait:       s.ackWait,
		})
		if err != nil {
			return fmt.Errorf("consumer %s: %w", sub.Name, err)
		}
		consume, err := consumer.Consume(func(msg jetstream.Msg) { s.handle(handlerCtx, sub, msg) })
		if err != nil {
			return fmt.Errorf("consume %s: %w", sub.Name, err)
		}
		s.consumes = append(s.consumes, consume)
	}
	if err := s.deleteUnused(ctx); err != nil {
		return err
	}
	// Only now: before Bus.Start there is no JetStream to ask.
	s.registry.MustRegister(newConsumerBacklog(s.bus, s.subs, s.log))
	return nil
}

// deleteUnused drops the consumers that no subscription names and nobody pulls from: the stream keeps a
// message until every consumer acked it, so one left by a rename would fill it.
func (s *Subscribers) deleteUnused(ctx context.Context) error {
	stream, err := s.bus.JetStream().Stream(ctx, StreamName)
	if err != nil {
		return fmt.Errorf("stream %s: %w", StreamName, err)
	}
	lister := stream.ListConsumers(ctx)
	var unused []string
	for info := range lister.Info() {
		named := slices.ContainsFunc(s.subs, func(sub Subscription) bool { return sub.Name == info.Name })
		if !named && info.NumWaiting == 0 {
			unused = append(unused, info.Name)
		}
	}
	if err := lister.Err(); err != nil {
		return fmt.Errorf("list consumers: %w", err)
	}
	for _, name := range unused {
		if err := stream.DeleteConsumer(ctx, name); err != nil && !errors.Is(err, jetstream.ErrConsumerNotFound) {
			return fmt.Errorf("delete consumer %s: %w", name, err)
		}
		s.log.InfoContext(ctx, "bus_consumer_deleted", "consumer", name)
	}
	return nil
}

func (s *Subscribers) Stop(context.Context) error {
	for _, c := range s.consumes {
		c.Drain()
		<-c.Closed()
	}
	return nil
}

func (s *Subscribers) handle(ctx context.Context, sub Subscription, msg jetstream.Msg) {
	meta, err := msg.Metadata()
	if err != nil {
		s.log.ErrorContext(ctx, "bus_message_invalid", "consumer", sub.Name, "error", err.Error())
		s.metrics.dead.WithLabelValues(sub.Name).Inc()
		_ = msg.Term()
		return
	}
	msgID := msg.Headers().Get(jetstream.MsgIDHeader)
	if msgID == "" {
		msgID = "seq:" + strconv.FormatUint(meta.Sequence.Stream, 10)
	}
	ctx, span := s.bus.Tracer().Start(ExtractTrace(ctx, msg.Headers()), "bus.consume",
		trace.WithSpanKind(trace.SpanKindConsumer),
		trace.WithAttributes(attribute.String("messaging.destination.name", msg.Subject()), attribute.String("messaging.consumer.group.name", sub.Name)))
	defer span.End()
	start := time.Now()
	err = s.apply(ctx, sub, msgID, msg.Data())
	s.metrics.duration.WithLabelValues(sub.Name).Observe(time.Since(start).Seconds())
	if err == nil {
		s.metrics.handled.WithLabelValues(sub.Name).Inc()
		_ = s.ack(msg)
		return
	}
	span.RecordError(err)
	span.SetStatus(codes.Error, "handler failed")
	attrs := []any{"consumer", sub.Name, "msg_id", msgID, "subject", msg.Subject(), "deliveries", meta.NumDelivered, "error", err.Error()}
	delay := s.retryDelay(meta.NumDelivered)
	if errors.Is(err, errUndecodable) || time.Since(meta.Timestamp)+delay >= s.retention {
		s.metrics.dead.WithLabelValues(sub.Name).Inc()
		s.log.ErrorContext(ctx, "bus_message_dead", attrs...)
		_ = msg.Term()
		return
	}
	s.metrics.retries.WithLabelValues(sub.Name).Inc()
	s.log.WarnContext(ctx, "bus_message_failed", attrs...)
	_ = msg.NakWithDelay(delay)
}

// apply turns a panic into a failure: delivery has no limit, so a panicking event would restart the server
// for as long as the stream keeps it.
func (s *Subscribers) apply(ctx context.Context, sub Subscription, msgID string, payload []byte) (err error) {
	defer func() {
		if r := recover(); r != nil {
			err = fmt.Errorf("%w: %v\n%s", errHandlerPanic, r, debug.Stack())
		}
	}()
	err = s.tx.InTx(ctx, func(ctx context.Context) error {
		first, err := db.New(Querier(ctx, s.pool)).AddInbox(ctx, db.AddInboxParams{Consumer: sub.Name, MsgID: msgID})
		if err != nil {
			return fmt.Errorf("inbox insert: %w", err)
		}
		if first == 0 {
			return nil
		}
		return sub.Handle(ctx, payload)
	})
	if err != nil {
		return fmt.Errorf("handle event: %w", err)
	}
	return nil
}

func (s *Subscribers) retryDelay(delivered uint64) time.Duration {
	d := s.firstRetry
	for i := uint64(1); i < delivered; i++ {
		d *= 2
		if d >= s.maxRetry {
			return s.maxRetry
		}
	}
	return d
}
