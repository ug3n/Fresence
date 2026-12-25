package protocol

import (
	"encoding/base64"
	"fmt"
)

const keySize = 32

var encoding = base64.RawURLEncoding.Strict()

func KeyOf(b []byte) Key {
	return Key(encoding.EncodeToString(b))
}

func (k Key) Decode() ([]byte, error) {
	b, err := encoding.DecodeString(string(k))
	if err != nil || len(b) != keySize {
		return nil, fmt.Errorf("%w: key %q", ErrMalformed, k)
	}
	return b, nil
}

func BytesOf(b []byte) Bytes {
	return Bytes(encoding.EncodeToString(b))
}

func (b Bytes) Decode() ([]byte, error) {
	d, err := encoding.DecodeString(string(b))
	if err != nil {
		return nil, fmt.Errorf("%w: %w", ErrMalformed, err)
	}
	return d, nil
}
