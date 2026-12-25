package protocol

import (
	"crypto/ed25519"
	"errors"
	"slices"
)

type Context string

const (
	ContextAuth      Context = "fresence/auth/v1"
	ContextRoomEvent Context = "fresence/room-event/v1"
	ContextCardV2    Context = "fresence/card/v2"
	ContextFeedOp    Context = "fresence/feed-op/v1"
)

var ErrMalformed = errors.New("protocol: malformed payload")

// SignBytes signs raw bytes for messages that are not JSON, such as proto links.
func SignBytes(ctx Context, key ed25519.PrivateKey, payload []byte) []byte {
	return ed25519.Sign(key, signedMessage(ctx, payload))
}

func VerifyBytes(ctx Context, key ed25519.PublicKey, payload, sig []byte) bool {
	return len(key) == ed25519.PublicKeySize && ed25519.Verify(key, signedMessage(ctx, payload), sig)
}

func signedMessage(ctx Context, payload []byte) []byte {
	return slices.Concat([]byte(ctx), []byte{0}, payload)
}
