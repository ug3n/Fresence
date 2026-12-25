package chain

import (
	"bytes"
	"fmt"
	"slices"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

type Rule string

const (
	RuleSignature      Rule = "signature"
	RuleMalformed      Rule = "malformed"
	RuleUnknownFeature Rule = "unknown_feature"
	RuleUnknownBody    Rule = "unknown_body"
	RuleGenesisFirst   Rule = "genesis_first"
	RuleGenesisSigner  Rule = "genesis_signer"
	RuleSeq            Rule = "seq"
	RulePrev           Rule = "prev"
	RuleClosed         Rule = "closed"
	RuleEmpty          Rule = "empty"
	RuleSignerInactive Rule = "signer_inactive"
	RuleDeviceKnown    Rule = "device_known"
	RuleRevokeTarget   Rule = "revoke_target"
	RuleCoSig          Rule = "co_sig"
)

// Rules lists every rule the validator can report; each has an invalid vector.
var Rules = []Rule{
	RuleSignature, RuleMalformed, RuleUnknownFeature, RuleUnknownBody, RuleGenesisFirst,
	RuleGenesisSigner, RuleSeq, RulePrev, RuleClosed, RuleEmpty, RuleSignerInactive,
	RuleDeviceKnown, RuleRevokeTarget, RuleCoSig,
}

// Violation is the error of a link that breaks a rule.
type Violation struct {
	Rule   Rule
	Detail string
}

func (v *Violation) Error() string {
	return "chain: " + string(v.Rule) + ": " + v.Detail
}

func violate(rule Rule, detail string) error {
	return &Violation{Rule: rule, Detail: detail}
}

// supportedFeatures are the required_features entries this build understands.
var supportedFeatures = map[string]bool{}

type Device struct {
	SignKey []byte
}

// State is the result of applying links in order. A failed apply leaves it unchanged.
type State struct {
	started  bool
	closed   bool
	seq      uint64
	headLink []byte
	id       []byte
	active   map[string]Device
	known    map[string]bool
	last     Event
}

type Kind string

const (
	KindGenesis      Kind = "genesis"
	KindAddDevice    Kind = "add_device"
	KindRevokeDevice Kind = "revoke_device"
	KindClose        Kind = "close"
)

// Event is what an applied link did; Device is the device added or revoked.
type Event struct {
	Kind   Kind
	Device []byte
}

func eventOf(link *identityv1.Link, sl SignedLink) Event {
	switch body := link.GetBody().(type) {
	case *identityv1.Link_Genesis:
		return Event{Kind: KindGenesis, Device: sl.Signer}
	case *identityv1.Link_AddDevice:
		return Event{Kind: KindAddDevice, Device: body.AddDevice.GetDevice().GetSignKey()}
	case *identityv1.Link_RevokeDevice:
		return Event{Kind: KindRevokeDevice, Device: body.RevokeDevice.GetDeviceId()}
	default:
		return Event{Kind: KindClose}
	}
}

func NewState() *State {
	return &State{active: map[string]Device{}, known: map[string]bool{}}
}

// Validate replays an accepted chain.
func Validate(links []SignedLink) (*State, error) {
	s := NewState()
	for i, l := range links {
		if err := s.Append(l); err != nil {
			return nil, fmt.Errorf("link %d: %w", i, err)
		}
	}
	return s, nil
}

// Append applies a new link; a failed one leaves the state unchanged.
func (s *State) Append(sl SignedLink) error {
	return s.apply(sl)
}

func (s *State) Started() bool { return s.started }

// Last describes the link applied most recently.
func (s *State) Last() Event { return s.last }

func (s *State) Closed() bool { return s.closed }

func (s *State) AccountID() []byte { return s.id }

// Head returns the seq and the hash the next link's prev must hold.
func (s *State) Head() (uint64, []byte) {
	return s.seq, Hash(s.headLink)
}

func (s *State) IsActive(deviceID []byte) bool {
	_, ok := s.active[string(deviceID)]
	return ok
}

func (s *State) ActiveCount() int { return len(s.active) }

// Active returns the active devices ordered by sign key.
func (s *State) Active() []Device {
	out := make([]Device, 0, len(s.active))
	for _, d := range s.active {
		out = append(out, d)
	}
	slices.SortFunc(out, func(a, b Device) int { return bytes.Compare(a.SignKey, b.SignKey) })
	return out
}

func (s *State) apply(sl SignedLink) error {
	if s.closed {
		return violate(RuleClosed, "the account is closed")
	}
	if s.started && len(s.active) == 0 {
		return violate(RuleEmpty, "the account has no active devices")
	}
	link, err := Open(sl)
	if err != nil {
		return err
	}
	if err := checkFeatures(link); err != nil {
		return err
	}
	if err := s.checkPosition(link); err != nil {
		return err
	}
	if err := s.applyBody(sl, link); err != nil {
		return err
	}
	s.seq = link.GetSeq()
	s.headLink = sl.Link
	s.started = true
	s.last = eventOf(link, sl)
	return nil
}

func (s *State) applyBody(sl SignedLink, link *identityv1.Link) error {
	switch body := link.GetBody().(type) {
	case *identityv1.Link_Genesis:
		return s.genesis(sl, body.Genesis)
	case *identityv1.Link_AddDevice:
		return s.addDevice(sl, body.AddDevice)
	case *identityv1.Link_RevokeDevice:
		return s.revokeDevice(sl, body.RevokeDevice)
	case *identityv1.Link_Close:
		if err := s.requireActive(sl.Signer); err != nil {
			return err
		}
		s.closed = true
		return nil
	default:
		return violate(RuleUnknownBody, "no body this validator knows")
	}
}

func checkFeatures(link *identityv1.Link) error {
	for _, f := range link.GetRequiredFeatures() {
		if !supportedFeatures[f] {
			return violate(RuleUnknownFeature, f)
		}
	}
	return nil
}

func (s *State) checkPosition(link *identityv1.Link) error {
	_, isGenesis := link.GetBody().(*identityv1.Link_Genesis)
	if isGenesis == s.started {
		return violate(RuleGenesisFirst, "the genesis must be the first link and only the first")
	}
	if !s.started {
		if link.GetSeq() != 0 {
			return violate(RuleSeq, "the genesis has seq 0")
		}
		if len(link.GetPrev()) != 0 {
			return violate(RulePrev, "the genesis has no prev")
		}
		return nil
	}
	if link.GetSeq() != s.seq+1 {
		return violate(RuleSeq, fmt.Sprintf("seq %d after head %d", link.GetSeq(), s.seq))
	}
	if !bytes.Equal(link.GetPrev(), Hash(s.headLink)) {
		return violate(RulePrev, "prev is not the hash of the head")
	}
	return nil
}

func (s *State) requireActive(signer []byte) error {
	if !s.IsActive(signer) {
		return violate(RuleSignerInactive, "the signer is not an active device")
	}
	return nil
}

func newDevice(d *identityv1.Device) (Device, error) {
	if len(d.GetSignKey()) != KeySize {
		return Device{}, violate(RuleMalformed, "a device key is 32 bytes")
	}
	return Device{SignKey: d.GetSignKey()}, nil
}

func (s *State) genesis(sl SignedLink, body *identityv1.Genesis) error {
	dev, err := newDevice(body.GetDevice())
	if err != nil {
		return err
	}
	if !bytes.Equal(sl.Signer, dev.SignKey) {
		return violate(RuleGenesisSigner, "the genesis is signed by another key than its device")
	}
	s.id = AccountID(sl)
	s.active[string(dev.SignKey)] = dev
	s.known[string(dev.SignKey)] = true
	return nil
}

func (s *State) addDevice(sl SignedLink, body *identityv1.AddDevice) error {
	dev, err := newDevice(body.GetDevice())
	if err != nil {
		return err
	}
	if s.known[string(dev.SignKey)] {
		return violate(RuleDeviceKnown, "the device is or was in the chain")
	}
	if err := s.requireActive(sl.Signer); err != nil {
		return err
	}
	if !protocol.VerifyBytes(ContextAddDevice, dev.SignKey, CoSigMessage(s.id, dev.SignKey), body.GetCoSig()) {
		return violate(RuleCoSig, "the added key did not sign account_id || device_key")
	}
	s.active[string(dev.SignKey)] = dev
	s.known[string(dev.SignKey)] = true
	return nil
}

func (s *State) revokeDevice(sl SignedLink, body *identityv1.RevokeDevice) error {
	if err := s.requireActive(sl.Signer); err != nil {
		return err
	}
	if !s.IsActive(body.GetDeviceId()) {
		return violate(RuleRevokeTarget, "the device is not active")
	}
	delete(s.active, string(body.GetDeviceId()))
	return nil
}
