package application

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"maps"
	"slices"
	"sync"
	"time"

	"github.com/prometheus/client_golang/prometheus"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	// PresenceTTL is how long a device key counts without a refresh; the bucket expires keys after the same time.
	PresenceTTL = platform.PresenceTTL
	// lastSeenInterval only bounds the loss of a crash: a stream that ends, a visible state that ends and an
	// expiry write the exact time, and an online account is shown as seen now.
	lastSeenInterval = 5 * time.Minute
)

type presenceEntry struct {
	state    PresenceState
	seenAt   time.Time
	revision uint64
}

// Presence is the replica's view of every device's stream in the presence bucket. A key that stops
// being refreshed, for example after a crash of its replica, drops out of the view after PresenceTTL
// on the local clock, since expiry of a key writes no delete marker.
type Presence struct {
	store    PresenceStore
	lastSeen LastSeenStore
	clock    platform.Clock
	log      *slog.Logger

	mu        sync.Mutex
	devices   map[string]map[string]presenceEntry
	online    map[string]bool
	connected map[string][]string
	lastTouch map[string]time.Time
	local     map[string]int
	// version is never pruned: a client ignores a version lower than the one it holds.
	version map[string]uint64
	// floor is the bucket's last revision when this replica began to follow it: no version told before is
	// above it, every write after it is.
	floor    uint64
	onChange func(account []byte, onlineFlipped bool)
}

func NewPresence(registry *prometheus.Registry, store PresenceStore, lastSeen LastSeenStore, clock platform.Clock, log *slog.Logger) *Presence {
	p := &Presence{
		store: store, lastSeen: lastSeen, clock: clock, log: log,
		devices: map[string]map[string]presenceEntry{}, online: map[string]bool{}, connected: map[string][]string{}, lastTouch: map[string]time.Time{}, local: map[string]int{}, version: map[string]uint64{},
	}
	registry.MustRegister(prometheus.NewGaugeFunc(prometheus.GaugeOpts{
		Name: "fresence_accounts_online", Help: "Accounts with a visible device online, from the presence bucket shared by replicas.",
	}, func() float64 { return float64(p.OnlineAccounts()) }))
	return p
}

// Start follows the bucket until ctx ends and sweeps expired entries every sweep.
func (p *Presence) Start(ctx context.Context, sweep time.Duration) error {
	floor, err := p.store.LastRevision(ctx)
	if err != nil {
		return fmt.Errorf("read the last presence revision: %w", err)
	}
	p.floor = floor
	if err := p.store.Watch(ctx, p.apply); err != nil {
		return fmt.Errorf("watch presence: %w", err)
	}
	go func() {
		t := time.NewTicker(sweep)
		defer t.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-t.C:
				p.expire(ctx)
			}
		}
	}()
	return nil
}

// apply takes a put or, with a nil state, a delete of a device key into the view. replayedAt is when
// the key was last written if the watch replays it from before the replica started, zero for live changes.
func (p *Presence) apply(account, device []byte, st *PresenceState, revision uint64, replayedAt time.Time) {
	a, d := string(account), string(device)
	p.mu.Lock()
	have, ok := p.devices[a][d]
	if ok && have.revision > revision {
		p.mu.Unlock()
		return
	}
	if (ok && visible(have.state)) || (st != nil && visible(*st)) {
		p.version[a] = max(p.version[a], revision)
	}
	if st == nil {
		delete(p.devices[a], d)
		if len(p.devices[a]) == 0 {
			delete(p.devices, a)
		}
	} else {
		seenAt := replayedAt
		if seenAt.IsZero() {
			seenAt = p.clock.Now()
		}
		if p.expired(seenAt) {
			p.mu.Unlock()
			return
		}
		if p.devices[a] == nil {
			p.devices[a] = map[string]presenceEntry{}
		}
		p.devices[a][d] = presenceEntry{state: *st, seenAt: seenAt, revision: revision}
	}
	changed, flipped := p.recompute(a)
	p.mu.Unlock()
	if changed && p.onChange != nil {
		p.onChange(account, flipped)
	}
}

func (p *Presence) expired(seenAt time.Time) bool {
	return seenAt.Before(p.clock.Now().Add(-PresenceTTL))
}

// expire drops devices whose key stopped being refreshed, as after a crash of their replica, and records
// the last refresh of an account that goes offline by it as its last seen.
func (p *Presence) expire(ctx context.Context) {
	changed := map[string]bool{}
	gone := map[string]time.Time{}
	var left []leftDevice
	p.mu.Lock()
	for a, devices := range p.devices {
		for d, e := range devices {
			if p.expired(e.seenAt) && p.local[a+"."+d] == 0 {
				delete(devices, d)
				left = append(left, leftDevice{account: a, device: d, at: e.seenAt})
				if visible(e.state) && e.seenAt.After(gone[a]) {
					gone[a] = e.seenAt
				}
			}
		}
		if len(devices) == 0 {
			delete(p.devices, a)
		}
		if moved, flipped := p.recompute(a); moved {
			changed[a] = flipped
		}
	}
	now := p.clock.Now()
	maps.DeleteFunc(p.lastTouch, func(_ string, at time.Time) bool { return now.Sub(at) >= lastSeenInterval })
	p.mu.Unlock()
	p.recordLeft(ctx, left)
	for a, flipped := range changed {
		account := []byte(a)
		if seen, ok := gone[a]; ok && !p.Online(account) {
			if err := p.lastSeen.TouchLastSeen(ctx, account, seen); err != nil {
				p.log.WarnContext(ctx, "delivery_last_seen_touch_failed", "error", err.Error())
			}
		}
		if p.onChange != nil {
			p.onChange(account, flipped)
		}
	}
}

type leftDevice struct {
	account, device string
	at              time.Time
}

func (p *Presence) recordLeft(ctx context.Context, left []leftDevice) {
	for _, d := range left {
		if err := p.lastSeen.TouchDeviceLastSeen(ctx, []byte(d.account), []byte(d.device), d.at); err != nil {
			p.log.WarnContext(ctx, "delivery_last_seen_touch_failed", "error", err.Error())
		}
	}
}

// recompute updates the online flag and the connected devices of an account and reports whether either
// changed, and whether the flag did; p.mu is held.
func (p *Presence) recompute(account string) (changed, flipped bool) {
	now := false
	for _, e := range p.devices[account] {
		if e.state.Present {
			now = true
		}
	}
	flipped = p.online[account] != now
	if now {
		p.online[account] = true
	} else {
		delete(p.online, account)
	}
	connected := slices.Sorted(maps.Keys(p.devices[account]))
	changed = flipped || !slices.Equal(p.connected[account], connected)
	if len(connected) == 0 {
		delete(p.connected, account)
	} else {
		p.connected[account] = connected
	}
	return changed, flipped
}

func visible(st PresenceState) bool { return st.Present }

// State is what the view holds for a device: the last put of its live stream on any replica.
func (p *Presence) State(account, device []byte) (PresenceState, bool) {
	p.mu.Lock()
	defer p.mu.Unlock()
	e, ok := p.devices[string(account)][string(device)]
	return e.state, ok
}

// HasStream reports whether the device holds a live stream on any replica, whatever its present flag.
func (p *Presence) HasStream(account, device []byte) bool {
	_, ok := p.State(account, device)
	return ok
}

// publish writes the state of a stream held by this replica, creating its key if there is none.
func (p *Presence) publish(ctx context.Context, account, device []byte, st PresenceState) error {
	prev, known := p.State(account, device)
	if err := p.touchOnChange(ctx, account, known && visible(prev), st); err != nil {
		return err
	}
	revision, err := p.store.Put(ctx, account, device, st)
	if err != nil {
		return fmt.Errorf("put presence: %w", err)
	}
	p.apply(account, device, &st, revision, time.Time{})
	return nil
}

// Change sets the state of a device's live stream on whatever replica holds it. It never creates a key, so it
// cannot bring back a stream that ended, and fails with ErrNoStream without one. The view takes the change
// from the watch, so it never applies it after a delete that followed.
func (p *Presence) Change(ctx context.Context, account, device []byte, st PresenceState) error {
	for {
		was, ok, err := p.store.Read(ctx, account, device)
		if err != nil {
			return fmt.Errorf("read presence: %w", err)
		}
		if !ok {
			return ErrNoStream
		}
		if err := p.touchOnChange(ctx, account, visible(was.State), st); err != nil {
			return err
		}
		_, err = p.store.Change(ctx, account, device, st, was)
		if errors.Is(err, ErrConflict) {
			continue
		}
		if err != nil {
			return fmt.Errorf("change presence: %w", err)
		}
		return nil
	}
}

// touchOnChange keeps last seen current while the account is visibly online and records the end of it.
func (p *Presence) touchOnChange(ctx context.Context, account []byte, wasVisible bool, st PresenceState) error {
	switch {
	case visible(st):
		return p.touch(ctx, account, !wasVisible)
	case wasVisible:
		return p.touch(ctx, account, true)
	}
	return nil
}

// Attach publishes the state of a stream held by this replica. Its entry is kept by the replica's own
// refreshes, so the sweep never drops it.
func (p *Presence) Attach(ctx context.Context, account, device []byte, st PresenceState) error {
	p.mu.Lock()
	p.local[string(account)+"."+string(device)]++
	p.mu.Unlock()
	if err := p.touchDevice(ctx, account, device, true); err != nil {
		return err
	}
	return p.publish(ctx, account, device, st)
}

// Refresh keeps the key of a live stream from expiring, with the state the view holds, or with fallback
// if the view has none.
func (p *Presence) Refresh(ctx context.Context, account, device []byte, fallback PresenceState) error {
	if err := p.refreshKey(ctx, account, device, fallback); err != nil {
		return err
	}
	return p.touchDevice(ctx, account, device, false)
}

func (p *Presence) refreshKey(ctx context.Context, account, device []byte, fallback PresenceState) error {
	p.mu.Lock()
	e, ok := p.devices[string(account)][string(device)]
	p.mu.Unlock()
	if !ok {
		return p.publish(ctx, account, device, fallback)
	}
	if visible(e.state) {
		if err := p.touch(ctx, account, false); err != nil {
			return err
		}
	}
	revision, err := p.store.Refresh(ctx, account, device, e.state, e.revision)
	if errors.Is(err, ErrConflict) {
		return nil
	}
	if err != nil {
		return fmt.Errorf("refresh presence: %w", err)
	}
	p.apply(account, device, &e.state, revision, time.Time{})
	return nil
}

// Remove ends one local stream of the device and drops its key with the last one, unless a stream on another
// replica wrote it last; touchLastSeen is false for a closed account, whose last seen is gone for good. The
// view changes when the watch reports the delete, so it never takes a replay of an earlier put after it.
func (p *Presence) Remove(ctx context.Context, account, device []byte, touchLastSeen bool) error {
	key := string(account) + "." + string(device)
	p.mu.Lock()
	if p.local[key] > 1 {
		p.local[key]--
		p.mu.Unlock()
		return nil
	}
	delete(p.local, key)
	last, known := p.devices[string(account)][string(device)]
	p.mu.Unlock()
	if known && visible(last.state) && touchLastSeen {
		if err := p.touch(ctx, account, true); err != nil {
			return err
		}
	}
	return p.drop(ctx, account, device)
}

// drop deletes the key of a device with no stream left here. It leaves a key another replica's stream wrote
// or a new stream here is about to own, and reads again when a write lands in between.
func (p *Presence) drop(ctx context.Context, account, device []byte) error {
	for {
		key, ok, err := p.store.Read(ctx, account, device)
		if err != nil {
			return fmt.Errorf("read presence: %w", err)
		}
		if !ok || !key.Own || p.streamsHere(account, device) {
			return nil
		}
		err = p.store.Delete(ctx, account, device, key.Revision)
		if errors.Is(err, ErrConflict) {
			continue
		}
		if err != nil {
			return fmt.Errorf("delete presence: %w", err)
		}
		return nil
	}
}

func (p *Presence) streamsHere(account, device []byte) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.local[string(account)+"."+string(device)] > 0
}

// SeeDevice records that a stream of the device ends now.
func (p *Presence) SeeDevice(ctx context.Context, account, device []byte) error {
	return p.touchDevice(ctx, account, device, true)
}

// ForgetDevice deletes the last seen of a revoked device.
func (p *Presence) ForgetDevice(ctx context.Context, account, device []byte) error {
	if err := p.lastSeen.DeleteDeviceLastSeen(ctx, account, device); err != nil {
		return fmt.Errorf("delete device last seen: %w", err)
	}
	return nil
}

// Forget deletes the last seen of an account that is gone for good.
func (p *Presence) Forget(ctx context.Context, account []byte) error {
	if err := p.lastSeen.DeleteLastSeen(ctx, account); err != nil {
		return fmt.Errorf("delete last seen: %w", err)
	}
	return nil
}

func (p *Presence) touch(ctx context.Context, account []byte, force bool) error {
	now := p.clock.Now()
	if !p.touchDue(string(account), now, force) {
		return nil
	}
	if err := p.lastSeen.TouchLastSeen(ctx, account, now); err != nil {
		return fmt.Errorf("touch last seen: %w", err)
	}
	return nil
}

func (p *Presence) touchDevice(ctx context.Context, account, device []byte, force bool) error {
	now := p.clock.Now()
	if !p.touchDue(string(account)+"."+string(device), now, force) {
		return nil
	}
	if err := p.lastSeen.TouchDeviceLastSeen(ctx, account, device, now); err != nil {
		return fmt.Errorf("touch device last seen: %w", err)
	}
	return nil
}

func (p *Presence) touchDue(key string, now time.Time, force bool) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	due := force || now.Sub(p.lastTouch[key]) >= lastSeenInterval
	if due {
		p.lastTouch[key] = now
	}
	return due
}

// Online reports whether the account has a present stream on any replica.
func (p *Presence) Online(account []byte) bool {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.online[string(account)]
}

// OnlineAccounts counts the accounts online right now.
func (p *Presence) OnlineAccounts() int {
	p.mu.Lock()
	defer p.mu.Unlock()
	return len(p.online)
}

// Snapshot returns online flag and last seen of each account.
func (p *Presence) Snapshot(ctx context.Context, accounts [][]byte) (map[string]PresenceView, error) {
	seen, err := p.lastSeen.LastSeen(ctx, accounts)
	if err != nil {
		return nil, fmt.Errorf("read last seen: %w", err)
	}
	out := make(map[string]PresenceView, len(accounts))
	p.mu.Lock()
	defer p.mu.Unlock()
	now := p.clock.Now()
	for _, a := range accounts {
		v := PresenceView{Online: p.online[string(a)], LastSeen: seen[string(a)], Version: max(p.floor, p.version[string(a)])}
		if v.Online {
			v.LastSeen = now
		}
		out[string(a)] = v
	}
	return out, nil
}

// Devices is what the account's own streams are told: the devices with a live stream and those seen before.
func (p *Presence) Devices(ctx context.Context, account []byte) ([]DevicePresence, error) {
	p.mu.Lock()
	connected := p.connected[string(account)]
	p.mu.Unlock()
	// Read after the view: a device that left the view had its last seen written before that.
	seen, err := p.lastSeen.DevicesLastSeen(ctx, account)
	if err != nil {
		return nil, fmt.Errorf("read device last seen: %w", err)
	}
	out := make([]DevicePresence, 0, len(connected)+len(seen))
	for _, d := range connected {
		out = append(out, DevicePresence{Device: []byte(d), Online: true})
		delete(seen, d)
	}
	for _, d := range slices.Sorted(maps.Keys(seen)) {
		out = append(out, DevicePresence{Device: []byte(d), LastSeen: seen[d]})
	}
	return out, nil
}

type DevicePresence struct {
	Device []byte
	// Online is true while the device holds a stream on any replica; LastSeen is zero then.
	Online   bool
	LastSeen time.Time
}

// PresenceView is what members are told about an account. Version is the highest revision of the
// presence bucket the replica has seen for the account's devices, but not below the replica's floor, so it
// never decreases, over restarts too, and is comparable across replicas; a change by expiry keeps the
// version of the last write.
type PresenceView struct {
	Online   bool
	LastSeen time.Time
	Version  uint64
}
