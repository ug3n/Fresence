package protocol

import (
	"crypto/ed25519"
	"errors"
	"testing"
)

func TestVerifyBytes(t *testing.T) {
	t.Parallel()
	pub, key, err := ed25519.GenerateKey(nil)
	if err != nil {
		t.Fatal(err)
	}
	other, _, err := ed25519.GenerateKey(nil)
	if err != nil {
		t.Fatal(err)
	}
	payload := []byte("payload")
	sig := SignBytes(ContextCardV2, key, payload)
	cases := []struct {
		name    string
		ctx     Context
		key     ed25519.PublicKey
		payload []byte
		want    bool
	}{
		{"valid", ContextCardV2, pub, payload, true},
		{"tampered payload", ContextCardV2, pub, []byte("payloae"), false},
		{"wrong context", ContextFeedOp, pub, payload, false},
		{"wrong key", ContextCardV2, other, payload, false},
		{"short key", ContextCardV2, ed25519.PublicKey{1, 2}, payload, false},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			t.Parallel()
			if got := VerifyBytes(c.ctx, c.key, c.payload, sig); got != c.want {
				t.Fatalf("got %v, want %v", got, c.want)
			}
		})
	}
}

func TestKeyDecode(t *testing.T) {
	t.Parallel()
	for _, k := range []Key{"", "short", KeyOf(make([]byte, 31)), KeyOf(make([]byte, 32)) + "=", "!" + KeyOf(make([]byte, 32))[1:]} {
		if _, err := k.Decode(); !errors.Is(err, ErrMalformed) {
			t.Errorf("%q: got %v", k, err)
		}
	}
	raw := []byte("0123456789abcdef0123456789abcdef")
	if got, err := KeyOf(raw).Decode(); err != nil || string(got) != string(raw) {
		t.Fatalf("round trip: %q %v", got, err)
	}
}
