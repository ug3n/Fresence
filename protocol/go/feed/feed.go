// Package feed holds the slot rules of a room's feed: sizes, slot derivation.
// Content is an MLS application message and carries no signature or key of its own.
package feed

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/binary"
	"fmt"
	"io"
	"time"

	"google.golang.org/protobuf/types/known/timestamppb"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	IDSize         = 32
	SlotSize       = 16
	SlotSecretSize = 32
	KeySize        = 32
	NonceSize      = 12
	gcmTagSize     = 16

	MaxOpBytes       = protocol.FeedOpMaxBytes
	MaxSlots         = protocol.FeedSlotsPerRoom
	MaxBytes         = protocol.FeedBytesPerRoom
	MaxKeysMailBytes = protocol.FeedKeysMailMaxBytes
	MaxExpiry        = protocol.FeedMaxExpiry

	MaxTombstones      = 4096
	TombstoneRetention = 30 * 24 * time.Hour
	PutsPerSecond      = 5
	PutBurst           = 30
)

// Rule names the check an op failed; errors use the same strings.
type Rule string

const (
	RuleMalformed Rule = "malformed"
	RuleTooLarge  Rule = "too_large"
	RuleExpiry    Rule = "expiry"
	RuleSignature Rule = "signature"
	RuleStaleRev  Rule = "stale_rev"
	RuleDecrypt   Rule = "decrypt"
)

// Violation is the error of an op that breaks a rule.
type Violation struct {
	Rule   Rule
	Detail string
}

func (v *Violation) Error() string {
	return "feed: " + string(v.Rule) + ": " + v.Detail
}

func violate(rule Rule, format string, args ...any) error {
	return &Violation{Rule: rule, Detail: fmt.Sprintf(format, args...)}
}

// Header is what an op says besides its content. A zero Expires is no expiry.
type Header struct {
	Account    []byte
	Room       []byte
	Slot       []byte
	Rev        uint64
	KeyDevice  []byte
	Generation uint32
	ChainSeq   uint64
	Expires    time.Time
}

// ExpiryOf is the proto timestamp of t, nil for a zero time.
func ExpiryOf(t time.Time) *timestamppb.Timestamp {
	if t.IsZero() {
		return nil
	}
	return timestamppb.New(t)
}

// DerivedSlot is the slot of a thing that replaces itself: HMAC-SHA256(secret, u32 len(kind) || kind ||
// target)[:16] with the length big-endian, so every device of the account that holds the slot secret names
// the same slot and the server learns no structure.
func DerivedSlot(secret []byte, kind string, target []byte) ([]byte, error) {
	if len(secret) != SlotSecretSize {
		return nil, violate(RuleMalformed, "slot secret of %d bytes", len(secret))
	}
	mac := hmac.New(sha256.New, secret)
	mac.Write(binary.BigEndian.AppendUint32(nil, uint32(len(kind)))) //nolint:gosec // a kind is a short constant
	mac.Write([]byte(kind))
	mac.Write(target)
	return mac.Sum(nil)[:SlotSize], nil
}

// RandomSlot is the slot of a thing that accumulates.
func RandomSlot(random io.Reader) ([]byte, error) {
	slot := make([]byte, SlotSize)
	if _, err := io.ReadFull(random, slot); err != nil {
		return nil, fmt.Errorf("feed: slot: %w", err)
	}
	return slot, nil
}
