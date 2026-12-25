package domain

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"time"
)

const URLLifetime = 10 * time.Minute

var ErrSignature = errors.New("download signature does not verify")

// Signer issues and checks the signatures of download URLs: HMAC-SHA256 over the object id and the
// expiry, under a secret shared by every replica.
type Signer struct {
	secret []byte
}

func NewSigner(secret []byte) Signer {
	return Signer{secret: secret}
}

func (s Signer) mac(id []byte, exp int64) []byte {
	h := hmac.New(sha256.New, s.secret)
	h.Write(id)
	h.Write(binary.BigEndian.AppendUint64(nil, uint64(exp))) //nolint:gosec // G115: a unix time, the same bits are hashed on both sides
	return h.Sum(nil)
}

func (s Signer) Sign(id []byte, exp time.Time) string {
	return base64.RawURLEncoding.EncodeToString(s.mac(id, exp.Unix()))
}

func (s Signer) Verify(id []byte, exp int64, sig string, now time.Time) error {
	got, err := base64.RawURLEncoding.Strict().DecodeString(sig)
	if err != nil || !hmac.Equal(got, s.mac(id, exp)) || !now.Before(time.Unix(exp, 0)) {
		return ErrSignature
	}
	return nil
}
