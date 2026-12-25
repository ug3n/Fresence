package domain_test

import (
	"errors"
	"testing"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
)

func TestCheckPack(t *testing.T) {
	t.Parallel()
	id := make([]byte, domain.PackIDBytes)
	tests := []struct {
		name       string
		id         []byte
		ciphertext []byte
		want       error
	}{
		{"valid", id, []byte{1}, nil},
		{"exactly 80 KiB", id, make([]byte, domain.MaxPackBytes), nil},
		{"80 KiB plus one", id, make([]byte, domain.MaxPackBytes+1), domain.ErrPackTooLarge},
		{"empty", id, nil, domain.ErrPackEmpty},
		{"short id", id[:16], []byte{1}, domain.ErrPackID},
		{"long id", make([]byte, domain.PackIDBytes+1), []byte{1}, domain.ErrPackID},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			t.Parallel()
			if got := domain.CheckPack(tt.id, tt.ciphertext); !errors.Is(got, tt.want) {
				t.Fatalf("got %v, want %v", got, tt.want)
			}
		})
	}
}

func TestCheckPackQuota(t *testing.T) {
	t.Parallel()
	if err := domain.CheckPackQuota(199, 200); err != nil {
		t.Fatalf("199 stored: %v", err)
	}
	if err := domain.CheckPackQuota(200, 200); !errors.Is(err, domain.ErrPackQuota) {
		t.Fatalf("200 stored: got %v", err)
	}
}
