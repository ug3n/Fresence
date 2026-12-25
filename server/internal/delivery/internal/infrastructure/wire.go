package infrastructure

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const flushTimeout = 5 * time.Second

var errBucketStatus = errors.New("unexpected presence bucket status")

func h(b []byte) string { return hex.EncodeToString(b) }

func isKeyExists(err error) bool { return errors.Is(err, jetstream.ErrKeyExists) }

// Wire is core NATS for the subjects outside JetStream.
type Wire struct {
	bus *platform.Bus
}

func NewWire(bus *platform.Bus) *Wire { return &Wire{bus: bus} }

func (w *Wire) Subscribe(subject string, fn func(ctx context.Context, subject string, data []byte)) (func(), error) {
	sub, err := w.bus.Conn().Subscribe(subject, func(m *nats.Msg) { fn(platform.ExtractTrace(context.Background(), m.Header), m.Subject, m.Data) })
	if err != nil {
		return nil, fmt.Errorf("subscribe %s: %w", subject, err)
	}
	return func() { _ = sub.Unsubscribe() }, nil
}

func (w *Wire) Flush() error {
	if err := w.bus.Conn().FlushTimeout(flushTimeout); err != nil {
		return fmt.Errorf("flush the bus connection: %w", err)
	}
	return nil
}

func (w *Wire) Publish(ctx context.Context, subject string, data []byte) error {
	msg := &nats.Msg{Subject: subject, Data: data, Header: nats.Header{}}
	platform.InjectTrace(ctx, msg.Header)
	if err := w.bus.Conn().PublishMsg(msg); err != nil {
		return fmt.Errorf("publish %s: %w", subject, err)
	}
	return nil
}

func (w *Wire) OnLost(fn func()) { w.bus.OnDisconnect(fn) }

const bucketTimeout = 3 * time.Second

// PresenceStore keeps one key per live stream in the presence bucket.
type PresenceStore struct {
	bus    *platform.Bus
	once   func() (jetstream.KeyValue, error)
	writer []byte
}

func NewPresenceStore(bus *platform.Bus) *PresenceStore {
	p := &PresenceStore{bus: bus, writer: []byte(rand.Text())}
	p.once = sync.OnceValues(func() (jetstream.KeyValue, error) {
		return bus.KeyValue(context.Background(), platform.BucketPresence)
	})
	return p
}

// inRequest bounds a call to the bucket that a request waits for: NATS answers in milliseconds or not at all, and
// without a deadline of its own the call would take the whole time of the request.
func inRequest(ctx context.Context) (context.Context, context.CancelFunc) {
	return context.WithTimeoutCause(ctx, bucketTimeout, application.ErrBusLost)
}

// busLost names a call that ran out of inRequest, and leaves an end of the request itself as it is.
func busLost(ctx context.Context, err error) error {
	if errors.Is(context.Cause(ctx), application.ErrBusLost) {
		return errors.Join(application.ErrBusLost, err)
	}
	return err
}

func presenceKey(account, device []byte) string { return h(account) + "." + h(device) }

// A presence value is the present flag followed by the writer.
func presenceValue(st application.PresenceState, writer []byte) []byte {
	return append([]byte{boolByte(st.Present)}, writer...)
}

func presenceState(value []byte) application.PresenceState {
	return application.PresenceState{Present: value[0] == 1}
}

func (p *PresenceStore) LastRevision(ctx context.Context) (uint64, error) {
	kv, err := p.once()
	if err != nil {
		return 0, err
	}
	status, err := kv.Status(ctx)
	if err != nil {
		return 0, fmt.Errorf("presence bucket status: %w", err)
	}
	bucket, ok := status.(*jetstream.KeyValueBucketStatus)
	if !ok {
		return 0, fmt.Errorf("%w: %T", errBucketStatus, status)
	}
	return bucket.StreamInfo().State.LastSeq, nil
}

func (p *PresenceStore) Read(ctx context.Context, account, device []byte) (application.PresenceKey, bool, error) {
	kv, err := p.once()
	if err != nil {
		return application.PresenceKey{}, false, err
	}
	ctx, done := inRequest(ctx)
	defer done()
	e, err := kv.Get(ctx, presenceKey(account, device))
	if errors.Is(err, jetstream.ErrKeyNotFound) {
		return application.PresenceKey{}, false, nil
	}
	if err != nil {
		return application.PresenceKey{}, false, fmt.Errorf("read presence: %w", busLost(ctx, err))
	}
	if len(e.Value()) == 0 {
		return application.PresenceKey{}, false, nil
	}
	writer := e.Value()[1:]
	return application.PresenceKey{
		State: presenceState(e.Value()), Revision: e.Revision(), Writer: writer, Own: bytes.Equal(writer, p.writer),
	}, true, nil
}

func (p *PresenceStore) Change(ctx context.Context, account, device []byte, st application.PresenceState, was application.PresenceKey) (uint64, error) {
	kv, err := p.once()
	if err != nil {
		return 0, err
	}
	ctx, done := inRequest(ctx)
	defer done()
	next, err := kv.Update(ctx, presenceKey(account, device), presenceValue(st, was.Writer), was.Revision)
	if errors.Is(err, jetstream.ErrKeyRevisionMismatch) || isKeyExists(err) {
		return 0, application.ErrConflict
	}
	if err != nil {
		return 0, fmt.Errorf("change presence: %w", busLost(ctx, err))
	}
	return next, nil
}

func (p *PresenceStore) Put(ctx context.Context, account, device []byte, st application.PresenceState) (uint64, error) {
	kv, err := p.once()
	if err != nil {
		return 0, err
	}
	revision, err := kv.Put(ctx, presenceKey(account, device), presenceValue(st, p.writer))
	if err != nil {
		return 0, fmt.Errorf("put presence: %w", err)
	}
	return revision, nil
}

func (p *PresenceStore) Refresh(ctx context.Context, account, device []byte, st application.PresenceState, revision uint64) (uint64, error) {
	kv, err := p.once()
	if err != nil {
		return 0, err
	}
	next, err := kv.Update(ctx, presenceKey(account, device), presenceValue(st, p.writer), revision)
	if isKeyExists(err) {
		return 0, application.ErrConflict
	}
	if err != nil {
		return 0, fmt.Errorf("refresh presence: %w", err)
	}
	return next, nil
}

func (p *PresenceStore) Delete(ctx context.Context, account, device []byte, revision uint64) error {
	kv, err := p.once()
	if err != nil {
		return err
	}
	err = kv.Delete(ctx, presenceKey(account, device), jetstream.LastRevision(revision))
	if errors.Is(err, jetstream.ErrKeyRevisionMismatch) {
		return application.ErrConflict
	}
	if err != nil && !errors.Is(err, jetstream.ErrKeyNotFound) {
		return fmt.Errorf("delete presence: %w", err)
	}
	return nil
}

// Watch reports every put and delete of presence keys, the current ones first; a nil state is a delete.
func (p *PresenceStore) Watch(ctx context.Context, fn func(account, device []byte, st *application.PresenceState, revision uint64, replayedAt time.Time)) error {
	kv, err := p.once()
	if err != nil {
		return err
	}
	w, err := kv.WatchAll(ctx)
	if err != nil {
		return fmt.Errorf("watch presence: %w", err)
	}
	go func() {
		defer func() { _ = w.Stop() }()
		replaying := true
		for {
			select {
			case <-ctx.Done():
				return
			case e, ok := <-w.Updates():
				if !ok {
					return
				}
				if e == nil {
					replaying = false
					continue
				}
				account, device, ok := splitPresenceKey(e.Key())
				if !ok {
					continue
				}
				var replayedAt time.Time
				if replaying {
					replayedAt = e.Created()
				}
				if e.Operation() != jetstream.KeyValuePut || len(e.Value()) == 0 {
					fn(account, device, nil, e.Revision(), replayedAt)
					continue
				}
				st := presenceState(e.Value())
				fn(account, device, &st, e.Revision(), replayedAt)
			}
		}
	}()
	return nil
}

func splitPresenceKey(key string) (account, device []byte, ok bool) {
	a, d, found := strings.Cut(key, ".")
	if !found {
		return nil, nil, false
	}
	account, aerr := hex.DecodeString(a)
	device, derr := hex.DecodeString(d)
	return account, device, aerr == nil && derr == nil
}

func boolByte(b bool) byte {
	if b {
		return 1
	}
	return 0
}
