package application

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"time"

	"golang.org/x/time/rate"
	"google.golang.org/protobuf/proto"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/identity/events"
	"github.com/ug3n/Fresence/server/internal/identity/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	registrationWindow = time.Hour

	appendRate  = rate.Limit(1)
	appendBurst = 60

	readRate  = rate.Limit(5)
	readBurst = 500
)

// Chain creates accounts and appends to their chains.
type Chain struct {
	store    Store
	tx       platform.TxManager
	outbox   platform.Outbox
	clock    platform.Clock
	settings Settings
	hooks    []platform.AccountHook

	registration *Registration
	appendLimits *platform.NetworkLimiter
	readLimits   *platform.NetworkLimiter
}

func NewChain(store Store, tx platform.TxManager, outbox platform.Outbox, clock platform.Clock, settings Settings, registration *Registration, hooks []platform.AccountHook) *Chain {
	return &Chain{
		store: store, tx: tx, outbox: outbox, clock: clock, settings: settings, registration: registration, hooks: hooks,
		appendLimits: platform.NewNetworkLimiter(clock, appendRate, appendBurst),
		readLimits:   platform.NewNetworkLimiter(clock, readRate, readBurst),
	}
}

// CreateAccount registers the account of a genesis link. The proof is checked first, outside any transaction;
// an account created without one (mode off, or optional with none sent) is counted against each of the
// caller's networks inside the transaction, as before proofs existed.
func (c *Chain) CreateAccount(ctx context.Context, genesis chain.SignedLink, networks []string, proof Proof) ([]byte, error) {
	now := c.clock.Now()
	account, err := domain.NewAccount(genesis)
	if err != nil {
		return nil, fmt.Errorf("genesis: %w", err)
	}
	id := account.ID()
	kind, err := c.registration.Admit(ctx, genesis, id, proof, networks)
	if err == nil {
		err = c.create(ctx, genesis, id, kind, networks, now)
	}
	c.registration.Observe(kind, err)
	if err != nil {
		return nil, fmt.Errorf("create account: %w", err)
	}
	return id, nil
}

func (c *Chain) create(ctx context.Context, genesis chain.SignedLink, id []byte, kind ProofKind, networks []string, now time.Time) error {
	err := c.tx.InTx(ctx, func(ctx context.Context) error {
		if kind == KindNone {
			if err := c.registration.Count(ctx, kind, id, networks, now); err != nil {
				return err
			}
		}
		if err := c.store.CreateAccount(ctx, id, string(kind), now); err != nil {
			return fmt.Errorf("create account: %w", err)
		}
		if err := c.claimDevice(ctx, genesis.Signer, id); err != nil {
			return err
		}
		if err := c.store.AddLink(ctx, id, 0, genesis); err != nil {
			return fmt.Errorf("add genesis: %w", err)
		}
		for _, hook := range c.hooks {
			if err := hook.AccountCreated(ctx, id); err != nil {
				return fmt.Errorf("account hook: %w", err)
			}
		}
		if err := c.add(ctx, events.SubjectAccountCreated, &events.AccountCreated{AccountId: id}); err != nil {
			return err
		}
		return c.publishAppended(ctx, id, 0)
	})
	if err != nil {
		return fmt.Errorf("create account transaction: %w", err)
	}
	return nil
}

// AppendLink validates a link against the stored head and stores it with its events in one transaction.
func (c *Chain) AppendLink(ctx context.Context, networks []string, id []byte, sl chain.SignedLink) (uint64, error) {
	if wait := c.appendLimits.Take(networks); wait > 0 {
		return 0, AppendRateLimitedError{RetryAfter: wait}
	}
	if _, err := chain.Open(sl); err != nil {
		return 0, fmt.Errorf("append link: %w", err)
	}
	if err := c.refuseStranger(ctx, id, sl.Signer); err != nil {
		return 0, fmt.Errorf("append link: %w", err)
	}
	var seq uint64
	err := c.tx.InTx(ctx, func(ctx context.Context) error {
		if err := c.store.LockAccount(ctx, id); err != nil {
			return fmt.Errorf("lock account: %w", err)
		}
		links, err := c.store.Links(ctx, id, -1)
		if err != nil {
			return fmt.Errorf("load chain: %w", err)
		}
		account, err := domain.LoadAccount(links)
		if err != nil {
			return fmt.Errorf("stored chain is invalid: %w", err)
		}
		head, _ := account.Head()
		event, err := account.Append(sl)
		if err != nil {
			return fmt.Errorf("append: %w", err)
		}
		seq = head + 1
		if err := c.store.AddLink(ctx, id, seq, sl); err != nil {
			return fmt.Errorf("add link: %w", err)
		}
		if err := c.publishAppended(ctx, id, seq); err != nil {
			return err
		}
		return c.applyEvent(ctx, id, event)
	})
	if err != nil {
		return 0, fmt.Errorf("append link: %w", err)
	}
	return seq, nil
}

// refuseStranger keeps a signer that cannot append away from the chain and its lock. It only ever refuses:
// the chain checks the signer again under the lock.
func (c *Chain) refuseStranger(ctx context.Context, id, signer []byte) error {
	live, err := c.store.DeviceLive(ctx, id, signer)
	if err != nil {
		return fmt.Errorf("check signer: %w", err)
	}
	if live {
		return nil
	}
	erased, err := c.store.ChainErased(ctx, id)
	if err != nil {
		return fmt.Errorf("check account: %w", err)
	}
	if erased {
		return ErrAccountNotFound
	}
	return &chain.Violation{Rule: chain.RuleSignerInactive, Detail: "the signer is not an active device of the account"}
}

// claimDevice makes a device key belong to one account for good. The chain validator sees one chain only,
// so the rule that no other account holds the key lives here, backed by a unique index.
func (c *Chain) claimDevice(ctx context.Context, device, account []byte) error {
	owner, err := c.store.ClaimDevice(ctx, device, account)
	if err != nil {
		return fmt.Errorf("claim device: %w", err)
	}
	if !bytes.Equal(owner, account) {
		return domain.ErrDeviceTaken
	}
	return nil
}

func (c *Chain) applyEvent(ctx context.Context, id []byte, event chain.Event) error {
	switch event.Kind {
	case chain.KindAddDevice:
		if err := c.claimDevice(ctx, event.Device, id); err != nil {
			return err
		}
		return c.add(ctx, events.SubjectDevicePaired, &events.DevicePaired{AccountId: id, DeviceId: event.Device})
	case chain.KindRevokeDevice:
		return c.revokeDevice(ctx, id, event.Device)
	case chain.KindClose:
		return c.closeAccount(ctx, id)
	case chain.KindGenesis:
	}
	return nil
}

// A delete of KeyPackages locks the counter of all accounts until commit, so revokeDevice, closeAccount and Erase
// run it last.
func (c *Chain) revokeDevice(ctx context.Context, id, device []byte) error {
	if err := c.store.MarkRevoked(ctx, id, device); err != nil {
		return fmt.Errorf("mark device revoked: %w", err)
	}
	if err := c.store.DeleteDeviceSessions(ctx, id, device); err != nil {
		return fmt.Errorf("drop sessions of the revoked device: %w", err)
	}
	if err := c.add(ctx, events.SubjectDeviceRevoked, &events.DeviceRevoked{AccountId: id, DeviceId: device}); err != nil {
		return err
	}
	if err := c.store.DeleteDeviceKeyPackages(ctx, id, device); err != nil {
		return fmt.Errorf("drop key packages of the revoked device: %w", err)
	}
	return nil
}

func (c *Chain) closeAccount(ctx context.Context, id []byte) error {
	if err := c.store.MarkClosed(ctx, id); err != nil {
		return fmt.Errorf("mark account closed: %w", err)
	}
	if err := c.store.DeleteAccountSessions(ctx, id); err != nil {
		return fmt.Errorf("drop sessions of the closed account: %w", err)
	}
	for _, hook := range c.hooks {
		if err := hook.AccountGone(ctx, id); err != nil {
			return fmt.Errorf("account hook: %w", err)
		}
	}
	if err := c.add(ctx, events.SubjectAccountGone, &events.AccountGone{AccountId: id}); err != nil {
		return err
	}
	if err := c.store.DeleteAccountKeyPackages(ctx, id); err != nil {
		return fmt.Errorf("drop key packages of the closed account: %w", err)
	}
	return nil
}

// ChainHeads returns the head of each existing account's chain, keyed by the account id as a string.
func (c *Chain) ChainHeads(ctx context.Context, accounts [][]byte) (map[string]uint64, error) {
	heads, err := c.store.Heads(ctx, accounts)
	if err != nil {
		return nil, fmt.Errorf("read chain heads: %w", err)
	}
	return heads, nil
}

// DeviceActive reports whether device is active in the account's chain and returns the chain head. In
// a transaction of the caller it waits for a pending append and holds new ones off until the end.
func (c *Chain) DeviceActive(ctx context.Context, id, device []byte) (uint64, bool, error) {
	var state AccountState
	var active bool
	err := c.tx.InTx(ctx, func(ctx context.Context) error {
		var err error
		state, active, err = activeShared(ctx, c.store, id, device)
		return err
	})
	if errors.Is(err, ErrAccountNotFound) {
		return 0, false, nil
	}
	if err != nil {
		return 0, false, fmt.Errorf("device active: %w", err)
	}
	return state.Head, active, nil
}

// DeviceActiveUnlocked is DeviceActive without the lock: an append may end the device right after the read.
func (c *Chain) DeviceActiveUnlocked(ctx context.Context, id, device []byte) (bool, error) {
	active, err := c.store.DeviceActive(ctx, id, device)
	if err != nil {
		return false, fmt.Errorf("device active unlocked: %w", err)
	}
	return active, nil
}

// ActiveOwnersUnlocked returns the account of each active one of the devices, keyed by the device id.
func (c *Chain) ActiveOwnersUnlocked(ctx context.Context, devices [][]byte) (map[string][]byte, error) {
	owners, err := c.store.ActiveOwners(ctx, devices)
	if err != nil {
		return nil, fmt.Errorf("active owners: %w", err)
	}
	return owners, nil
}

// activeShared reads the stored projection of the chain under a shared account lock, so a concurrent append
// that revokes a device or closes the account either commits before the read or waits for the caller's
// transaction. The device is active when the account is open and the device is in the chain and not revoked.
func activeShared(ctx context.Context, store Store, id, device []byte) (AccountState, bool, error) {
	state, err := store.LockAccountShared(ctx, id)
	if err != nil {
		return AccountState{}, false, fmt.Errorf("lock account: %w", err)
	}
	if state.Closed {
		return state, false, nil
	}
	live, err := store.DeviceLive(ctx, id, device)
	if err != nil {
		return AccountState{}, false, fmt.Errorf("check device: %w", err)
	}
	return state, live, nil
}

// GetChain returns the links after afterSeq (-1 for the whole chain) and whether the account was erased; the
// links of an erased account stay served.
func (c *Chain) GetChain(ctx context.Context, networks []string, id []byte, afterSeq int64) (links []chain.SignedLink, erased bool, err error) {
	if wait := c.readLimits.Take(networks); wait > 0 {
		return nil, false, ChainReadRateLimitedError{RetryAfter: wait}
	}
	links, err = c.store.Links(ctx, id, afterSeq)
	if err != nil {
		return nil, false, fmt.Errorf("load chain: %w", err)
	}
	erased, err = c.store.ChainErased(ctx, id)
	if err != nil {
		return nil, false, fmt.Errorf("check account: %w", err)
	}
	return links, erased, nil
}

// Erase removes an account's sessions, device owners and KeyPackages and keeps its id and signed links, so
// the genesis link cannot create it again and other devices still validate its credentials; it is the
// operator path for a person without devices.
func (c *Chain) Erase(ctx context.Context, id []byte) error {
	err := c.tx.InTx(ctx, func(ctx context.Context) error {
		if err := c.store.LockAccount(ctx, id); err != nil {
			return fmt.Errorf("lock account: %w", err)
		}
		erased, err := c.store.EraseAccount(ctx, id, c.clock.Now())
		if err != nil {
			return fmt.Errorf("erase account: %w", err)
		}
		if !erased {
			return ErrAccountNotFound
		}
		if err := c.store.DeleteDeviceOwners(ctx, id); err != nil {
			return fmt.Errorf("delete device owners: %w", err)
		}
		if err := c.store.DeleteAccountSessions(ctx, id); err != nil {
			return fmt.Errorf("delete sessions: %w", err)
		}
		if err := c.add(ctx, events.SubjectAccountGone, &events.AccountGone{AccountId: id}); err != nil {
			return err
		}
		if err := c.store.DeleteAccountKeyPackages(ctx, id); err != nil {
			return fmt.Errorf("delete key packages: %w", err)
		}
		return nil
	})
	if err != nil {
		return fmt.Errorf("erase account: %w", err)
	}
	return nil
}

func (c *Chain) publishAppended(ctx context.Context, id []byte, seq uint64) error {
	return c.add(ctx, events.SubjectChainAppended, &events.ChainAppended{AccountId: id, Seq: seq})
}

func (c *Chain) add(ctx context.Context, subject string, event proto.Message) error {
	if err := c.outbox.Add(ctx, subject, event); err != nil {
		return fmt.Errorf("publish %s: %w", subject, err)
	}
	return nil
}
