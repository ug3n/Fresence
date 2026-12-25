package feed_test

import (
	"encoding/base64"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/ug3n/Fresence/protocol/go/feed"
)

var enc = base64.RawURLEncoding

func TestSlotVectors(t *testing.T) {
	t.Parallel()
	raw, err := os.ReadFile(filepath.Join("..", "..", "tests", "testdata", "vectors", "feed", "slot.json"))
	if err != nil {
		t.Fatal(err)
	}
	var vectors []struct {
		Secret string `json:"secret"`
		Kind   string `json:"kind"`
		Target string `json:"target"`
		Slot   string `json:"slot"`
	}
	if err := json.Unmarshal(raw, &vectors); err != nil {
		t.Fatal(err)
	}
	if len(vectors) == 0 {
		t.Fatal("no slot vectors")
	}
	for _, v := range vectors {
		secret, err := enc.DecodeString(v.Secret)
		if err != nil {
			t.Fatal(err)
		}
		target, err := enc.DecodeString(v.Target)
		if err != nil {
			t.Fatal(err)
		}
		slot, err := feed.DerivedSlot(secret, v.Kind, target)
		if err != nil || enc.EncodeToString(slot) != v.Slot {
			t.Errorf("%s: slot %x, %v", v.Kind, slot, err)
		}
	}
}
