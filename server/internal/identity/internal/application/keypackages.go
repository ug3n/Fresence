package application

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"time"

	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	keyPackageMaxBytes = 1280
	keyPackageBatchMax = 64
	keyPackageStockMax = 128
	keyPackageTotalMax = 1 << 30
	keyPackageLifetime = 180 * 24 * time.Hour
	claimMaxDevices    = 16
	claimRate          = rate.Limit(1)
	claimBurst         = 60
	writeRate          = rate.Limit(1)
	writeBurst         = 60
)

// Tuning changes the caps of identity in tests.
type Tuning struct {
	// KeyPackageTotal caps the bytes of one-use KeyPackages of all accounts; zero keeps 1 GiB.
	KeyPackageTotal int64
	// ProvisionTotal caps the bytes of live messages of the pairing relay; zero keeps 64 MiB.
	ProvisionTotal int64
}

var ErrDeviceInactive = errors.New("device is not active")

// ClaimedKeyPackage is the KeyPackage handed out for one device.
type ClaimedKeyPackage struct {
	Device     []byte
	KeyPackage []byte
}

// KeyPackages keeps the one-use KeyPackages of active devices and hands each out once.
type KeyPackages struct {
	store  Store
	tx     platform.TxManager
	clock  platform.Clock
	total  int64
	claims *platform.KeyedLimiter
	writes *platform.KeyedLimiter
	stock  *claimWindows
}

func NewKeyPackages(store Store, tx platform.TxManager, clock platform.Clock, tuning Tuning) *KeyPackages {
	total := tuning.KeyPackageTotal
	if total == 0 {
		total = keyPackageTotalMax
	}
	return &KeyPackages{
		store: store, tx: tx, clock: clock, total: total,
		claims: platform.NewKeyedLimiter(clock, claimRate, claimBurst), stock: newClaimWindows(clock),
		writes: platform.NewKeyedLimiter(clock, writeRate, writeBurst),
	}
}

// Publish and DeleteStale take from one budget: both hold the counter of all accounts until commit.
func (k *KeyPackages) takeWrite(account []byte) error {
	if wait := k.writes.Take(string(account)); wait > 0 {
		return KeyPackageRateLimitedError{RetryAfter: wait}
	}
	return nil
}

// Publish stores KeyPackages of an active device and returns how many the device holds.
func (k *KeyPackages) Publish(ctx context.Context, account, device []byte, keyPackages [][]byte, lastResort []byte) (int, error) {
	if !validBatch(keyPackages, lastResort) {
		return 0, ErrKeyPackageInvalid
	}
	if err := k.takeWrite(account); err != nil {
		return 0, err
	}
	stock := 0
	err := k.tx.InTx(ctx, func(ctx context.Context) error {
		state, active, err := activeShared(ctx, k.store, account, device)
		if err != nil {
			return fmt.Errorf("check device: %w", err)
		}
		if state.Closed {
			return ErrAccountClosed
		}
		if !active {
			return ErrDeviceInactive
		}
		if err := k.store.LockKeyPackages(ctx, device); err != nil {
			return fmt.Errorf("lock key packages: %w", err)
		}
		held, err := k.store.CountKeyPackages(ctx, account, device)
		if err != nil {
			return fmt.Errorf("count key packages: %w", err)
		}
		if held+len(keyPackages) > keyPackageStockMax {
			return ErrKeyPackageQuota
		}
		now := k.clock.Now()
		if err := k.storeLastResort(ctx, account, device, lastResort, now); err != nil {
			return err
		}
		if err := k.addWithinShare(ctx, account, device, keyPackages, now); err != nil {
			return err
		}
		stock = held + len(keyPackages)
		return nil
	})
	if err != nil {
		return 0, fmt.Errorf("publish key packages: %w", err)
	}
	return stock, nil
}

// The usage is read after the insert: the insert locks the counter of all accounts until commit, so publishes
// running at once cannot pass the share together.
func (k *KeyPackages) addWithinShare(ctx context.Context, account, device []byte, keyPackages [][]byte, now time.Time) error {
	if len(keyPackages) == 0 {
		return nil
	}
	if err := k.store.AddKeyPackages(ctx, account, device, keyPackages, now); err != nil {
		return fmt.Errorf("add key packages: %w", err)
	}
	usage, err := k.store.KeyPackageUsage(ctx, account)
	if err != nil {
		return fmt.Errorf("key package usage: %w", err)
	}
	added := int64(0)
	for _, kp := range keyPackages {
		added += int64(len(kp))
	}
	limit := usage.Devices * keyPackageStockMax * keyPackageMaxBytes
	if usage.AccountBytes > platform.FairShare(limit, k.total, usage.TotalBytes-added) {
		return ErrKeyPackageQuota
	}
	return nil
}

// DeleteStale removes the device's unclaimed KeyPackages created before the cutoff and returns how many it removed and
// how many it still holds.
func (k *KeyPackages) DeleteStale(ctx context.Context, account, device []byte, before time.Time) (deleted, stock int, err error) {
	if err := k.takeWrite(account); err != nil {
		return 0, 0, err
	}
	err = k.tx.InTx(ctx, func(ctx context.Context) error {
		state, active, err := activeShared(ctx, k.store, account, device)
		if err != nil {
			return fmt.Errorf("check device: %w", err)
		}
		if state.Closed {
			return ErrAccountClosed
		}
		if !active {
			return ErrDeviceInactive
		}
		n, err := k.store.DeleteDeviceKeyPackagesBefore(ctx, account, device, before)
		if err != nil {
			return fmt.Errorf("delete stale key packages: %w", err)
		}
		held, err := k.store.CountKeyPackages(ctx, account, device)
		if err != nil {
			return fmt.Errorf("count key packages: %w", err)
		}
		deleted, stock = int(n), held
		return nil
	})
	if err != nil {
		return 0, 0, fmt.Errorf("delete stale key packages: %w", err)
	}
	return deleted, stock, nil
}

// Claim hands out at most one KeyPackage per requested device that is active in the account, each one-use
// KeyPackage once and the device's last-resort KeyPackage, which a claim does not consume, when no other is left; a revoked key, a device of another account, a closed or unknown account and an empty stock give no entry.
// A claimer account may claim from one target device claimPerWindow times in claimWindow; a claim over that
// refuses the whole call and takes nothing.
func (k *KeyPackages) Claim(ctx context.Context, claimer, callerDevice []byte, account []byte, devices [][]byte) ([]ClaimedKeyPackage, error) {
	if len(devices) > claimMaxDevices {
		return nil, ErrClaimTooWide
	}
	if wait := k.claims.Take(string(callerDevice)); wait > 0 {
		return nil, ClaimRateLimitedError{RetryAfter: wait}
	}
	var claimed []ClaimedKeyPackage
	err := k.tx.InTx(ctx, func(ctx context.Context) error {
		claimed = claimed[:0]
		since := k.clock.Now().Add(-keyPackageLifetime)
		if err := k.holdOwnAccount(ctx, claimer, account); err != nil {
			return err
		}
		var targets [][]byte
		for i, device := range devices {
			if hasDevice(devices[:i], device) {
				continue
			}
			active, err := k.store.DeviceActive(ctx, account, device)
			if err != nil {
				return fmt.Errorf("check device: %w", err)
			}
			if active {
				targets = append(targets, device)
			}
		}
		if wait := k.takeFromStock(claimer, account, targets); wait > 0 {
			return ClaimRateLimitedError{RetryAfter: wait}
		}
		for _, device := range targets {
			kp, found, err := k.takeOrLastResort(ctx, account, device, since)
			if err != nil {
				return err
			}
			if found {
				claimed = append(claimed, ClaimedKeyPackage{Device: device, KeyPackage: kp})
			}
		}
		return nil
	})
	if err != nil {
		return nil, fmt.Errorf("claim key packages: %w", err)
	}
	return claimed, nil
}

// holdOwnAccount keeps a revocation out of a claim of the claimer's own devices. A claim of another account
// takes no lock on it, so that a stranger cannot hold its revocation off.
func (k *KeyPackages) holdOwnAccount(ctx context.Context, claimer, account []byte) error {
	if !bytes.Equal(claimer, account) {
		return nil
	}
	if _, err := k.store.LockAccountShared(ctx, account); err != nil && !errors.Is(err, ErrAccountNotFound) {
		return fmt.Errorf("lock account: %w", err)
	}
	return nil
}

// An account adding its own devices is bounded by the per-device claim rate only: the per-target window protects a
// device's stock from other accounts, and one account may need a KeyPackage per group it holds.
func (k *KeyPackages) takeFromStock(claimer, account []byte, targets [][]byte) time.Duration {
	if bytes.Equal(claimer, account) {
		return 0
	}
	return k.stock.take(claimer, targets)
}

func validBatch(keyPackages [][]byte, lastResort []byte) bool {
	if len(keyPackages) > keyPackageBatchMax || len(keyPackages) == 0 && len(lastResort) == 0 || len(lastResort) > keyPackageMaxBytes {
		return false
	}
	for _, kp := range keyPackages {
		if len(kp) == 0 || len(kp) > keyPackageMaxBytes {
			return false
		}
	}
	return true
}

func (k *KeyPackages) storeLastResort(ctx context.Context, account, device, lastResort []byte, now time.Time) error {
	if len(lastResort) == 0 {
		return nil
	}
	if err := k.store.SetLastResortKeyPackage(ctx, account, device, lastResort, now); err != nil {
		return fmt.Errorf("set last resort key package: %w", err)
	}
	return nil
}

func (k *KeyPackages) takeOrLastResort(ctx context.Context, account, device []byte, since time.Time) ([]byte, bool, error) {
	kp, found, err := k.store.TakeKeyPackage(ctx, account, device, since)
	if err != nil {
		return nil, false, fmt.Errorf("take key package: %w", err)
	}
	if found {
		return kp, true, nil
	}
	kp, found, err = k.store.LastResortKeyPackage(ctx, account, device)
	if err != nil {
		return nil, false, fmt.Errorf("last resort key package: %w", err)
	}
	return kp, found, nil
}

func hasDevice(devices [][]byte, device []byte) bool {
	for _, d := range devices {
		if bytes.Equal(d, device) {
			return true
		}
	}
	return false
}
