package application

import (
	"context"
	"fmt"
	"time"

	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	provisionChannelIDBytes = 16
	provisionMessageMax     = 16 << 10
	provisionMessagesMax    = 3
	provisionLifetime       = 10 * time.Minute

	provisionPollRate  = rate.Limit(5)
	provisionPollBurst = 100

	// What a network may send in the lifetime of a channel; a real pairing is three messages of 346 bytes.
	provisionSendBytes     = 32 << 10
	provisionMessageCharge = 256
	provisionTotalMax      = 64 << 20
)

// Provision relays the sealed messages of a pairing between two devices that share a channel id.
type Provision struct {
	store Store
	tx    platform.TxManager
	clock platform.Clock
	total int64
	polls *platform.NetworkLimiter
	sends *platform.NetworkLimiter
}

func NewProvision(store Store, tx platform.TxManager, clock platform.Clock, tuning Tuning) *Provision {
	total := tuning.ProvisionTotal
	if total == 0 {
		total = provisionTotalMax
	}
	sendRate := rate.Limit(provisionSendBytes / provisionLifetime.Seconds())
	return &Provision{
		store: store, tx: tx, clock: clock, total: total,
		polls: platform.NewNetworkLimiter(clock, provisionPollRate, provisionPollBurst),
		sends: platform.NewNetworkLimiter(clock, sendRate, provisionSendBytes),
	}
}

// Send appends a message to the channel and returns its seq, starting from 1. A channel takes three messages
// and drops them all ten minutes after its first one.
func (p *Provision) Send(ctx context.Context, networks []string, channel, message []byte) (int, error) {
	if len(channel) != provisionChannelIDBytes {
		return 0, ErrProvisionChannelID
	}
	if len(message) == 0 || len(message) > provisionMessageMax {
		return 0, ErrProvisionTooLarge
	}
	if wait := p.sends.TakeN(networks, len(message)+provisionMessageCharge); wait > 0 {
		return 0, ProvisionRateLimitedError{RetryAfter: wait}
	}
	now := p.clock.Now()
	seq := 0
	err := p.tx.InTx(ctx, func(ctx context.Context) error {
		if err := p.store.LockChannel(ctx, channel); err != nil {
			return fmt.Errorf("lock channel: %w", err)
		}
		state, err := p.store.ProvisionState(ctx, channel)
		if err != nil {
			return fmt.Errorf("read channel: %w", err)
		}
		expires := now.Add(provisionLifetime)
		if state.Found && !state.Expires.After(now) {
			if err := p.store.DeleteProvisionChannel(ctx, channel); err != nil {
				return fmt.Errorf("drop expired channel: %w", err)
			}
			state = ProvisionChannelState{}
		}
		if state.Found {
			expires = state.Expires
		}
		if state.Messages >= provisionMessagesMax {
			return ErrProvisionChannelFull
		}
		seq = state.LastSeq + 1
		return p.addWithinTotal(ctx, channel, seq, message, expires)
	})
	if err != nil {
		return 0, fmt.Errorf("send provision message: %w", err)
	}
	return seq, nil
}

// The usage is read after the insert: the insert locks the counter until commit, so sends running at once
// cannot pass the total together.
func (p *Provision) addWithinTotal(ctx context.Context, channel []byte, seq int, message []byte, expires time.Time) error {
	if err := p.store.AddProvisionMessage(ctx, channel, seq, message, expires); err != nil {
		return fmt.Errorf("add provision message: %w", err)
	}
	usage, err := p.store.ProvisionUsage(ctx)
	if err != nil {
		return fmt.Errorf("provision usage: %w", err)
	}
	if usage > p.total {
		return ProvisionRateLimitedError{RetryAfter: cleanupInterval}
	}
	return nil
}

// Receive returns the messages of the channel with a seq above after that are live at the returned time.
func (p *Provision) Receive(ctx context.Context, networks []string, channel []byte, after int) ([]ProvisionMessage, time.Time, error) {
	if len(channel) != provisionChannelIDBytes {
		return nil, time.Time{}, ErrProvisionChannelID
	}
	if wait := p.polls.Take(networks); wait > 0 {
		return nil, time.Time{}, ProvisionRateLimitedError{RetryAfter: wait}
	}
	now := p.clock.Now()
	messages, err := p.store.ProvisionMessages(ctx, channel, after, now)
	if err != nil {
		return nil, time.Time{}, fmt.Errorf("read provision messages: %w", err)
	}
	return messages, now, nil
}
