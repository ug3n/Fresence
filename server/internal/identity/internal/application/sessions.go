package application

import (
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"time"

	"golang.org/x/time/rate"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	nonceLifetime = 60 * time.Second
	tokenLifetime = 24 * time.Hour
	randomSize    = 32

	maxDeviceSessions = 8

	// A link poll every 2 s costs one Challenge and one SignIn, half a token a second from each bucket.
	signInRate  = rate.Limit(1)
	signInBurst = 30
)

type Session struct {
	Token   string
	Account []byte
	Expires time.Time
	Issued  time.Time
}

// Sessions issues nonces, exchanges signed proofs for tokens and resolves tokens to principals.
type Sessions struct {
	store    Store
	tx       platform.TxManager
	clock    platform.Clock
	settings Settings

	challengeLimits *platform.NetworkLimiter
	signInLimits    *platform.NetworkLimiter
}

func NewSessions(store Store, tx platform.TxManager, clock platform.Clock, settings Settings) *Sessions {
	return &Sessions{
		store: store, tx: tx, clock: clock, settings: settings,
		challengeLimits: platform.NewNetworkLimiter(clock, signInRate, signInBurst),
		signInLimits:    platform.NewNetworkLimiter(clock, signInRate, signInBurst),
	}
}

func (s *Sessions) Challenge(ctx context.Context, networks []string) ([]byte, error) {
	if wait := s.challengeLimits.Take(networks); wait > 0 {
		return nil, SignInRateLimitedError{RetryAfter: wait}
	}
	nonce, err := randomBytes()
	if err != nil {
		return nil, err
	}
	if err := s.store.AddNonce(ctx, nonce, s.clock.Now().Add(nonceLifetime)); err != nil {
		return nil, fmt.Errorf("store nonce: %w", err)
	}
	return nonce, nil
}

// SignIn checks the device's signature over the proof before parsing it, then trades the nonce
// for a token. Any failure of the proof is ErrInvalidProof.
func (s *Sessions) SignIn(ctx context.Context, networks []string, deviceID, proofBytes, sig []byte) (Session, error) {
	if wait := s.signInLimits.Take(networks); wait > 0 {
		return Session{}, SignInRateLimitedError{RetryAfter: wait}
	}
	if !protocol.VerifyBytes(protocol.ContextAuth, deviceID, proofBytes, sig) {
		return Session{}, ErrInvalidProof
	}
	proof := &identityv1.AuthProof{}
	if err := proto.Unmarshal(proofBytes, proof); err != nil {
		return Session{}, ErrInvalidProof
	}
	if !bytes.Equal(proof.GetDeviceId(), deviceID) || proof.GetServerOrigin() != s.settings.Origin {
		return Session{}, ErrInvalidProof
	}
	token, err := randomBytes()
	if err != nil {
		return Session{}, err
	}
	session := Session{Token: base64.RawURLEncoding.EncodeToString(token)}
	err = s.tx.InTx(ctx, func(ctx context.Context) error {
		now := s.clock.Now()
		fresh, err := s.store.ConsumeNonce(ctx, proof.GetNonce(), now)
		if err != nil {
			return fmt.Errorf("consume nonce: %w", err)
		}
		if !fresh {
			return ErrInvalidProof
		}
		account, err := s.accountOf(ctx, proof.GetAccountId(), deviceID)
		if err != nil {
			return err
		}
		_, active, err := activeShared(ctx, s.store, account, deviceID)
		if errors.Is(err, ErrAccountNotFound) {
			return ErrInvalidProof
		}
		if err != nil {
			return err
		}
		if !active {
			return ErrInvalidProof
		}
		session.Account = account
		session.Issued = now
		session.Expires = now.Add(tokenLifetime)
		clientPlatform, clientVersion := platform.ClientOf(ctx)
		client := Client{Platform: clientPlatform, Version: clientVersion}
		return s.storeSession(ctx, hashToken(session.Token), account, deviceID, session.Expires, client)
	})
	if err != nil {
		return Session{}, fmt.Errorf("sign in: %w", err)
	}
	return session, nil
}

// The lock makes the count of sessions exact when sign-ins of one device run at once.
func (s *Sessions) storeSession(ctx context.Context, tokenHash, account, device []byte, expires time.Time, client Client) error {
	if err := s.store.LockSessions(ctx, device); err != nil {
		return fmt.Errorf("lock sessions: %w", err)
	}
	if err := s.store.TrimDeviceSessions(ctx, account, device, maxDeviceSessions-1); err != nil {
		return fmt.Errorf("trim sessions: %w", err)
	}
	if err := s.store.AddSession(ctx, tokenHash, account, device, expires, client); err != nil {
		return fmt.Errorf("store session: %w", err)
	}
	return nil
}

// accountOf returns the signed account, or for an empty one the account that holds the device key. A key
// belongs to one account until it is erased, so the lookup cannot pick between two; whether the device is
// still active is checked after it under the account lock, the same way as for a signed account.
func (s *Sessions) accountOf(ctx context.Context, signed, device []byte) ([]byte, error) {
	if len(signed) > 0 {
		return signed, nil
	}
	owner, found, err := s.store.DeviceOwner(ctx, device)
	if err != nil {
		return nil, fmt.Errorf("look up device owner: %w", err)
	}
	if !found {
		return nil, ErrInvalidProof
	}
	return owner, nil
}

// Authenticate implements platform.Authenticator. Account and device are hex.
func (s *Sessions) Authenticate(ctx context.Context, token string) (platform.Principal, error) {
	account, device, expires, found, err := s.store.Session(ctx, hashToken(token), s.clock.Now())
	if err != nil {
		return platform.Principal{}, fmt.Errorf("look up session: %w", err)
	}
	if !found {
		return platform.Principal{}, platform.ErrInvalidToken
	}
	return platform.Principal{Account: hex.EncodeToString(account), Device: hex.EncodeToString(device), Expires: expires}, nil
}

func hashToken(token string) []byte {
	sum := sha256.Sum256([]byte(token))
	return sum[:]
}

func randomBytes() ([]byte, error) {
	b := make([]byte, randomSize)
	if _, err := rand.Read(b); err != nil {
		return nil, fmt.Errorf("random bytes: %w", err)
	}
	return b, nil
}
