package application

import (
	"cmp"
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/binary"
	"errors"
	"fmt"
	"math/bits"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"golang.org/x/crypto/argon2"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	challengeWindow  = 10 * time.Minute
	powHashBytes     = 32
	maxPowNonceBytes = 64

	registrationHashLabel = "fresence/registration/v1"

	defaultIntegrityLimit = 10
	defaultPowBits        = 4
	defaultPowMemoryKiB   = 4096
	defaultPowIterations  = 2
	defaultPowParallelism = 1
)

// Proof is what a CreateAccount request carried; Kind is KindNone without one.
type Proof struct {
	Kind      ProofKind
	Challenge []byte
	Nonce     []byte
	Token     []byte
}

// Challenge is what GetRegistrationChallenge returns.
type Challenge struct {
	Value     []byte
	Pow       PowParams
	ExpiresAt time.Time
	Accepted  []ProofKind
}

// Registration decides whether a CreateAccount request may proceed: the proof mode, the challenge, the
// proof of work and the per-network attempt limit.
type Registration struct {
	store          RegistrationStore
	tx             platform.TxManager
	clock          platform.Clock
	mode           ProofMode
	key            []byte
	pow            PowParams
	limit          int
	integrity      IntegrityVerifier
	integrityLimit int
	hasVerify      bool
	results        *prometheus.CounterVec
}

// NewRegistration registers fresence_registration_total. A nil integrity verifier is DisabledIntegrity.
func NewRegistration(
	registry *prometheus.Registry, store Store, tx platform.TxManager, clock platform.Clock, settings Settings, integrity IntegrityVerifier,
) *Registration {
	s := settings.Registration
	_, disabled := integrity.(DisabledIntegrity)
	r := &Registration{
		store: store, tx: tx, clock: clock, mode: s.Mode, key: s.Key, limit: settings.RegistrationLimit,
		integrity: integrity, hasVerify: integrity != nil && !disabled,
		pow: PowParams{
			Bits:        cmp.Or(s.Pow.Bits, defaultPowBits),
			MemoryKiB:   cmp.Or(s.Pow.MemoryKiB, defaultPowMemoryKiB),
			Iterations:  cmp.Or(s.Pow.Iterations, defaultPowIterations),
			Parallelism: cmp.Or(s.Pow.Parallelism, defaultPowParallelism),
		},
		results: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "fresence_registration_total", Help: "CreateAccount calls by proof kind and result.",
		}, []string{"kind", "result"}),
	}
	if r.integrity == nil {
		r.integrity = DisabledIntegrity{}
	}
	r.integrityLimit = cmp.Or(s.IntegrityLimit, defaultIntegrityLimit)
	registry.MustRegister(r.results)
	return r
}

// Challenge derives the challenge of the caller's network from the key and the current window; nothing is stored.
func (r *Registration) Challenge(networks []string) Challenge {
	now := r.clock.Now()
	window := windowOf(now)
	return Challenge{
		Value:     r.challengeFor(window, networks[0]),
		Pow:       r.pow,
		ExpiresAt: time.Unix((window+2)*int64(challengeWindow/time.Second), 0),
		Accepted:  r.acceptedKinds(),
	}
}

func (r *Registration) acceptedKinds() []ProofKind {
	switch {
	case r.mode == ModeOff || r.mode == "":
		return nil
	case r.hasVerify:
		return []ProofKind{KindIntegrity, KindPow}
	default:
		return []ProofKind{KindPow}
	}
}

func windowOf(t time.Time) int64 { return t.Unix() / int64(challengeWindow/time.Second) }

func (r *Registration) challengeFor(window int64, network string) []byte {
	mac := hmac.New(sha256.New, r.key)
	_ = binary.Write(mac, binary.BigEndian, window)
	mac.Write([]byte(network))
	return mac.Sum(nil)
}

// RegistrationHash is what both proofs cover: SHA-256 of the label and the genesis link bytes.
func RegistrationHash(genesis chain.SignedLink) []byte {
	h := sha256.New()
	h.Write([]byte(registrationHashLabel))
	h.Write(genesis.Link)
	return h.Sum(nil)
}

// Admit applies the mode to a request before its transaction opens. A proof that reaches verification spends
// the network's allowance whether or not it is valid; a request that is refused for the limit does not. The
// kind comes back with an error too, so the caller can count the refusal.
func (r *Registration) Admit(ctx context.Context, genesis chain.SignedLink, id []byte, proof Proof, networks []string) (ProofKind, error) {
	if r.mode == ModeOff || r.mode == "" {
		return KindNone, nil
	}
	proof.Kind = cmp.Or(proof.Kind, KindNone)
	if proof.Kind == KindNone {
		if r.mode == ModeRequired {
			return KindNone, ErrProofRequired
		}
		return KindNone, nil
	}
	now := r.clock.Now()
	if err := r.tx.InTx(ctx, func(ctx context.Context) error { return r.Count(ctx, proof.Kind, id, networks, now) }); err != nil {
		return proof.Kind, fmt.Errorf("count registration attempt: %w", err)
	}
	hash := RegistrationHash(genesis)
	switch proof.Kind {
	case KindPow:
		return KindPow, r.verifyPow(proof, hash, networks[0], now)
	case KindIntegrity:
		if err := r.integrity.Verify(ctx, proof.Token, hash, now); err != nil {
			return KindIntegrity, fmt.Errorf("verify integrity token: %w", err)
		}
		return KindIntegrity, nil
	case KindNone:
		return KindNone, nil
	}
	return proof.Kind, ErrProofInvalid
}

// Count records an attempt of the kind on each of the caller's networks, narrowest first; every wider
// network allows platform.WiderNetworkFactor times more. It runs in the caller's transaction.
func (r *Registration) Count(ctx context.Context, kind ProofKind, id []byte, networks []string, now time.Time) error {
	limit := r.limit
	if kind == KindIntegrity {
		limit = r.integrityLimit
	}
	for _, network := range networks {
		if err := r.countOne(ctx, network, kind, limit, id, now); err != nil {
			return err
		}
		limit *= platform.WiderNetworkFactor
	}
	return nil
}

func (r *Registration) countOne(ctx context.Context, network string, kind ProofKind, limit int, id []byte, now time.Time) error {
	if err := r.store.LockNetwork(ctx, network); err != nil {
		return fmt.Errorf("lock network: %w", err)
	}
	blocking, limited, err := r.store.BlockingRegistration(ctx, network, string(kind), now.Add(-registrationWindow), limit)
	if err != nil {
		return fmt.Errorf("check registration limit: %w", err)
	}
	if limited {
		return RegistrationRateLimitedError{RetryAfter: blocking.Add(registrationWindow).Sub(now)}
	}
	if err := r.store.AddRegistration(ctx, network, string(kind), id, now); err != nil {
		return fmt.Errorf("add registration: %w", err)
	}
	return nil
}

// verifyPow accepts a challenge of the current or the previous window for the caller's network, and a nonce
// that meets the difficulty configured now, whatever it was when the challenge was issued.
func (r *Registration) verifyPow(proof Proof, hash []byte, network string, now time.Time) error {
	if len(proof.Nonce) > maxPowNonceBytes {
		return fmt.Errorf("%w: nonce too long", ErrProofInvalid)
	}
	window := windowOf(now)
	if !hmac.Equal(proof.Challenge, r.challengeFor(window, network)) && !hmac.Equal(proof.Challenge, r.challengeFor(window-1, network)) {
		return fmt.Errorf("%w: challenge is not ours for this network and time", ErrProofInvalid)
	}
	password := append(append(append([]byte{}, proof.Challenge...), hash...), proof.Nonce...)
	sum := argon2.IDKey(password, proof.Challenge, r.pow.Iterations, r.pow.MemoryKiB, uint8(min(r.pow.Parallelism, 255)), powHashBytes)
	if leadingZeroBits(sum) < r.pow.Bits {
		return fmt.Errorf("%w: not enough leading zero bits", ErrProofInvalid)
	}
	return nil
}

func leadingZeroBits(sum []byte) uint32 {
	var n uint32
	for _, b := range sum {
		if b != 0 {
			return n + uint32(bits.LeadingZeros8(b)) //nolint:gosec // at most 8
		}
		n += 8
	}
	return n
}

// Observe counts the outcome of a CreateAccount call. Errors that are not a registration verdict are not counted.
func (r *Registration) Observe(kind ProofKind, err error) {
	var limited RegistrationRateLimitedError
	var unavailable IntegrityUnavailableError
	result := ""
	switch {
	case err == nil:
		result = "ok"
	case errors.Is(err, ErrProofRequired):
		result = "missing"
	case errors.Is(err, ErrProofInvalid):
		result = "invalid"
	case errors.As(err, &limited):
		result = "rate_limited"
	case errors.As(err, &unavailable):
		result = "unavailable"
	default:
		return
	}
	r.results.WithLabelValues(string(kind), result).Inc()
}
