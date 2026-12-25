package domain

import (
	"errors"
	"fmt"

	"github.com/ug3n/Fresence/protocol/go/chain"
)

const (
	MaxDevices    = 10
	MaxLinkBytes  = 4 << 10
	MaxChainLinks = 1024
)

var (
	ErrDeviceQuota  = errors.New("account device quota exceeded")
	ErrChainQuota   = errors.New("account chain length quota exceeded")
	ErrDeviceTaken  = errors.New("device key belongs to another account")
	ErrLinkTooLarge = errors.New("chain link exceeds the size limit")
	ErrLastDevice   = errors.New("the link revokes the last active device")
)

// Account is the chain of one account with the quotas the chain itself does not carry.
type Account struct {
	state *chain.State
}

// NewAccount starts an account from its genesis link.
func NewAccount(genesis chain.SignedLink) (*Account, error) {
	a := &Account{state: chain.NewState()}
	if _, err := a.Append(genesis); err != nil {
		return nil, fmt.Errorf("genesis: %w", err)
	}
	return a, nil
}

// LoadAccount replays a stored chain.
func LoadAccount(links []chain.SignedLink) (*Account, error) {
	state, err := chain.Validate(links)
	if err != nil {
		return nil, fmt.Errorf("replay chain: %w", err)
	}
	return &Account{state: state}, nil
}

func (a *Account) ID() []byte { return a.state.AccountID() }

func (a *Account) Closed() bool { return a.state.Closed() }

func (a *Account) CanSignIn(deviceID []byte) bool {
	return !a.state.Closed() && a.state.IsActive(deviceID)
}

// Head returns the seq and hash the next link must follow.
func (a *Account) Head() (uint64, []byte) { return a.state.Head() }

// Append validates a link and applies the quotas. After an error the account is spent: load it again.
func (a *Account) Append(sl chain.SignedLink) (chain.Event, error) {
	if len(sl.Link) > MaxLinkBytes {
		return chain.Event{}, ErrLinkTooLarge
	}
	if err := a.state.Append(sl); err != nil {
		return chain.Event{}, fmt.Errorf("append link: %w", err)
	}
	event := a.state.Last()
	head, _ := a.state.Head()
	switch {
	case head >= MaxChainLinks && event.Kind != chain.KindRevokeDevice && event.Kind != chain.KindClose:
		return chain.Event{}, ErrChainQuota
	case event.Kind == chain.KindRevokeDevice && a.state.ActiveCount() == 0:
		return chain.Event{}, ErrLastDevice
	case event.Kind == chain.KindAddDevice && a.state.ActiveCount() > MaxDevices:
		return chain.Event{}, ErrDeviceQuota
	}
	return event, nil
}
