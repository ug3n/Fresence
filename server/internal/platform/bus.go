package platform

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"
	"go.opentelemetry.io/otel/trace"
)

const (
	StreamName      = "EVENTS"
	streamSubjects  = "events.>"
	duplicateWindow = 2 * time.Minute
	eventRetention  = 7 * 24 * time.Hour
	// JetStream reserves it against its store limit when the stream is created; about 1.9M events.
	maxStreamBytes = 512 << 20
)

var errBusNotStarted = errors.New("bus not started")

type Bus struct {
	cfg    Config
	log    *slog.Logger
	tracer trace.Tracer
	conn   *nats.Conn
	js     jetstream.JetStream

	mu     sync.Mutex
	onLost []func()
}

// OnDisconnect registers fn to run whenever the connection is lost: core subscriptions miss messages
// while it is down, so their owners must start over.
func (b *Bus) OnDisconnect(fn func()) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.onLost = append(b.onLost, fn)
}

func (b *Bus) notifyLost() {
	b.mu.Lock()
	fns := append([]func(){}, b.onLost...)
	b.mu.Unlock()
	for _, fn := range fns {
		fn()
	}
}

func NewBus(cfg Config, log *slog.Logger, tp trace.TracerProvider) *Bus {
	return &Bus{cfg: cfg, log: log, tracer: tp.Tracer(TracerScope)}
}

func (b *Bus) Tracer() trace.Tracer { return b.tracer }

func (b *Bus) Start(ctx context.Context) error {
	conn, err := nats.Connect(b.cfg.NATSURL,
		nats.MaxReconnects(-1),
		nats.ReconnectWait(500*time.Millisecond),
		nats.DisconnectErrHandler(func(_ *nats.Conn, err error) {
			b.log.WarnContext(ctx, "bus_disconnected", "error", fmt.Sprint(err))
			b.notifyLost()
		}),
		nats.ReconnectHandler(func(*nats.Conn) { b.log.InfoContext(ctx, "bus_reconnected") }),
	)
	if err != nil {
		return fmt.Errorf("nats %s: %w", b.cfg.NATSURL, err)
	}
	js, err := jetstream.New(conn)
	if err != nil {
		conn.Close()
		return fmt.Errorf("jetstream: %w", err)
	}
	if _, err := js.CreateOrUpdateStream(ctx, jetstream.StreamConfig{
		Name:       StreamName,
		Subjects:   []string{streamSubjects},
		Storage:    jetstream.FileStorage,
		Duplicates: duplicateWindow,
		MaxAge:     eventRetention,
		// An event stays only until every consumer acked it. A full stream refuses the publish instead
		// of dropping an unacked event, and the row waits in the outbox.
		Retention: jetstream.InterestPolicy,
		Discard:   jetstream.DiscardNew,
		MaxBytes:  maxStreamBytes,
	}); err != nil {
		conn.Close()
		return fmt.Errorf("stream %s: %w", StreamName, err)
	}
	b.conn, b.js = conn, js
	if err := b.provisionKV(ctx); err != nil {
		conn.Close()
		return err
	}
	return nil
}

func (b *Bus) Stop(context.Context) error {
	if b.conn == nil {
		return nil
	}
	if err := b.conn.Drain(); err != nil {
		b.log.Warn("bus_drain_failed", "error", err.Error())
		b.conn.Close()
	}
	return nil
}

func (b *Bus) JetStream() jetstream.JetStream {
	return b.js
}

func (b *Bus) Ping(ctx context.Context) error {
	if b.js == nil {
		return errBusNotStarted
	}
	if _, err := b.js.AccountInfo(ctx); err != nil {
		return fmt.Errorf("jetstream account info: %w", err)
	}
	return nil
}
