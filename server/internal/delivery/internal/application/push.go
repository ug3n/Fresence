package application

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"sync/atomic"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/otel/trace"
	"golang.org/x/time/rate"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	ProviderFCM = "fcm"

	maxPushTokenBytes = 4096
	pushTimeout       = 10 * time.Second
	pushPause         = 30 * time.Second
	parallelPushes    = 16

	pushSent      = "sent"
	pushGone      = "gone"
	pushFailed    = "failed"
	pushCapped    = "capped"
	pushSkipped   = "skipped"
	pushStreaming = "streaming"

	// The app sets or clears its target when the FCM token or the notification permission changes.
	targetChangeBurst = 10
	targetChangeEvery = 10 * time.Second
)

// PushTargets keeps the push target of each device.
type PushTargets struct {
	store   PushStore
	tx      platform.TxManager
	clock   platform.Clock
	changes *platform.KeyedLimiter
}

func NewPushTargets(store PushStore, tx platform.TxManager, clock platform.Clock) *PushTargets {
	return &PushTargets{
		store: store, tx: tx, clock: clock,
		changes: platform.NewKeyedLimiter(clock, rate.Every(targetChangeEvery), targetChangeBurst),
	}
}

func (t *PushTargets) limit(from Principal) error {
	if wait := t.changes.Take(string(from.Device)); wait > 0 {
		return RateLimitedError{Reason: errorsv1.ErrorReason_ERROR_REASON_RATE_LIMITED, RetryAfter: wait}
	}
	return nil
}

// Set makes provider and token the push target of the caller's device.
func (t *PushTargets) Set(ctx context.Context, from Principal, provider, token string) error {
	if err := t.limit(from); err != nil {
		return err
	}
	if provider != ProviderFCM || token == "" || len(token) > maxPushTokenBytes {
		return ErrInvalidPushTarget
	}
	target := PushTarget{Account: from.Account, Device: from.Device, Provider: provider, Token: token}
	err := t.tx.InTx(ctx, func(ctx context.Context) error { return t.store.SetPushTarget(ctx, target, t.clock.Now()) })
	if err != nil {
		return fmt.Errorf("set push target: %w", err)
	}
	return nil
}

func (t *PushTargets) Clear(ctx context.Context, from Principal) error {
	if err := t.limit(from); err != nil {
		return err
	}
	if err := t.store.ForgetPushToken(ctx, from.Device); err != nil {
		return fmt.Errorf("clear push target: %w", err)
	}
	return nil
}

func (t *PushTargets) RevokeDevice(ctx context.Context, device []byte) error {
	if err := t.store.DeletePushTarget(ctx, device); err != nil {
		return fmt.Errorf("delete push target of a revoked device: %w", err)
	}
	return nil
}

func (t *PushTargets) CloseAccount(ctx context.Context, account []byte) error {
	if err := t.store.DeleteAccountPushTargets(ctx, account); err != nil {
		return fmt.Errorf("delete push targets of a closed account: %w", err)
	}
	return nil
}

// Wakes turns an entry appended to a group log into pushes; it runs in one replica per event.
type Wakes struct {
	store   PushStore
	rooms   Rooms
	streams *Presence
	sender  PushSender
	clock   platform.Clock
	log     *slog.Logger
	pushes  *prometheus.CounterVec

	pausedUntil atomic.Pointer[time.Time]
}

func NewWakes(registry *prometheus.Registry, store PushStore, rooms Rooms, streams *Presence, sender PushSender, clock platform.Clock, log *slog.Logger) *Wakes {
	w := &Wakes{
		store: store, rooms: rooms, streams: streams, sender: sender, clock: clock, log: log,
		pushes: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "fresence_push_total", Help: "Wake pushes by result: sent, gone (the provider forgot the token), failed, capped (a device limit), skipped (no credentials, or the provider timed out a moment ago) or streaming (the device has a live stream).",
		}, []string{"result"}),
	}
	registry.MustRegister(w.pushes)
	for _, result := range []string{pushSent, pushGone, pushFailed, pushCapped, pushSkipped, pushStreaming} {
		w.pushes.WithLabelValues(result)
	}
	return w
}

// Deliver pushes the devices of the accounts routed to the group that have a target and no live stream, except the sender.
func (w *Wakes) Deliver(ctx context.Context, group, sender []byte) error {
	accounts, err := w.rooms.Members(ctx, group)
	if err != nil {
		return fmt.Errorf("list members: %w", err)
	}
	return w.DeliverTo(ctx, accounts, sender)
}

// DeliverTo pushes the devices of the named accounts, such as those a Welcome is for, which are not routed to the group
// yet. It claims the pushes in the transaction of ctx and sends them once that has committed.
func (w *Wakes) DeliverTo(ctx context.Context, accounts [][]byte, sender []byte) error {
	return w.deliver(ctx, accounts, func(device []byte) bool { return !bytes.Equal(device, sender) })
}

func (w *Wakes) DeliverToDevice(ctx context.Context, account, device []byte) error {
	return w.deliver(ctx, [][]byte{account}, func(d []byte) bool { return bytes.Equal(d, device) })
}

//nolint:contextcheck // the sends must not inherit the committed transaction of ctx
func (w *Wakes) deliver(ctx context.Context, accounts [][]byte, wanted func(device []byte) bool) error {
	devices, err := w.store.PushDevices(ctx, accounts)
	if err != nil {
		return fmt.Errorf("list push devices: %w", err)
	}
	var asleep [][]byte
	for _, d := range devices {
		if !wanted(d.Device) {
			continue
		}
		if w.streams.HasStream(d.Account, d.Device) {
			w.pushes.WithLabelValues(pushStreaming).Inc()
			continue
		}
		asleep = append(asleep, d.Device)
	}
	if len(asleep) == 0 {
		return nil
	}
	claimed, err := w.store.ClaimPushes(ctx, asleep, w.clock.Now())
	if err != nil {
		return fmt.Errorf("claim pushes: %w", err)
	}
	w.pushes.WithLabelValues(pushCapped).Add(float64(len(asleep) - len(claimed)))
	outsideTx := trace.ContextWithSpanContext(context.Background(), trace.SpanContextFromContext(ctx))
	platform.AfterCommit(ctx, func() { w.sendAll(outsideTx, claimed) })
	return nil
}

func (w *Wakes) sendAll(ctx context.Context, claimed []ClaimedPush) {
	var sends sync.WaitGroup
	slots := make(chan struct{}, parallelPushes)
	for _, c := range claimed {
		slots <- struct{}{}
		sends.Go(func() {
			defer func() { <-slots }()
			w.send(ctx, c)
		})
	}
	sends.Wait()
}

// send drops the push while the provider is paused: wakes are best effort, and the consumer of the events sends one
// batch after another, so waiting out each timeout would hold back every later wake.
func (w *Wakes) send(ctx context.Context, c ClaimedPush) {
	if until := w.pausedUntil.Load(); until != nil && w.clock.Now().Before(*until) {
		w.pushes.WithLabelValues(pushSkipped).Inc()
		return
	}
	sendCtx, cancel := context.WithTimeout(ctx, pushTimeout)
	defer cancel()
	gone, err := w.sender.Push(sendCtx, c.Token)
	switch {
	case errors.Is(err, ErrPushDisabled):
		w.pushes.WithLabelValues(pushSkipped).Inc()
	case gone:
		w.pushes.WithLabelValues(pushGone).Inc()
		if err := w.store.ForgetPushTokenIf(ctx, c.Device, c.Token); err != nil {
			w.log.WarnContext(ctx, "push_token_forget_failed", "error", err.Error())
		}
	case err != nil:
		if errors.Is(sendCtx.Err(), context.DeadlineExceeded) {
			until := w.clock.Now().Add(pushPause)
			w.pausedUntil.Store(&until)
		}
		w.log.WarnContext(ctx, "push_send_failed", "error", err.Error())
		w.pushes.WithLabelValues(pushFailed).Inc()
	default:
		w.pushes.WithLabelValues(pushSent).Inc()
	}
}
