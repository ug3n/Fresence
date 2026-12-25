package domain_test

import (
	"errors"
	"testing"

	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func pad(msg []byte, size int) []byte {
	return append(msg, make([]byte, size-len(msg))...)
}

func TestMessageAndCommitLimits(t *testing.T) {
	t.Parallel()
	group := make([]byte, domain.GroupIDSize)
	cases := []struct {
		name    string
		call    mls.Call
		content uint8
		size    int
		want    error
	}{
		{"message at 320 KiB", mls.SendMessage, mls.ContentApplication, 320 << 10, nil},
		{"message over 320 KiB", mls.SendMessage, mls.ContentApplication, 320<<10 + 1, domain.ErrTooLarge},
		{"commit at 320 KiB", mls.SendCommit, mls.ContentCommit, 320 << 10, nil},
		{"commit over 320 KiB", mls.SendCommit, mls.ContentCommit, 320<<10 + 1, domain.ErrTooLarge},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			t.Parallel()
			_, err := domain.CheckMessage(group, pad(testkit.MLSMessage(group, 0, c.content), c.size), c.call)
			if !errors.Is(err, c.want) {
				t.Fatalf("got %v, want %v", err, c.want)
			}
		})
	}
}

func TestWelcomeLimitIsTwiceTheLargestMeasured(t *testing.T) {
	t.Parallel()
	device := domain.Device{Account: make([]byte, domain.AccountIDSize), Device: make([]byte, domain.DeviceIDSize)}
	welcome := func(size int) []domain.Welcome {
		return []domain.Welcome{{To: device, KeyRef: []byte{1}, Bytes: make([]byte, size)}}
	}
	const largestAt500Leaves = 159853
	if err := domain.CheckWelcomes(welcome(2 * largestAt500Leaves)); err != nil {
		t.Fatalf("twice the largest measured Welcome is refused: %v", err)
	}
	if err := domain.CheckWelcomes(welcome(320 << 10)); err != nil {
		t.Fatalf("320 KiB: %v", err)
	}
	if err := domain.CheckWelcomes(welcome(320<<10 + 1)); !errors.Is(err, domain.ErrTooLarge) {
		t.Fatalf("320 KiB + 1: %v", err)
	}
}
