package catalog_test

import (
	"crypto/rand"
	"fmt"
	"testing"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/catalog"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const packsTotalCap = 4 << 20

func (w *world) putPacksUntilRefused(owner *person, label string) int {
	w.t.Helper()
	for i := range platform.DefaultTierLimits.Linked.MaxPacks {
		ciphertext := make([]byte, 80<<10)
		_, _ = rand.Read(ciphertext)
		if err := w.putPack(owner, packID(fmt.Sprintf("%s/%d", label, i)), ciphertext); err != nil {
			platformtest.Expect(w.t, err, connect.CodeResourceExhausted, "pack_quota")
			return i
		}
	}
	w.t.Fatalf("%s was never refused", label)
	return 0
}

func TestPacksOfAllAccountsTogetherHaveACap(t *testing.T) {
	t.Parallel()
	w := newWorld(t, nil, fx.Supply(&catalog.Tuning{PackTotal: packsTotalCap}))
	var owners []*person
	var stored []int
	total := 0

	for a := range 6 {
		label := fmt.Sprintf("owner%d", a)
		owners = append(owners, w.register(label))
		stored = append(stored, w.putPacksUntilRefused(owners[a], label))
		total += stored[a] * (80 << 10)
	}

	if total > packsTotalCap {
		t.Fatalf("%d bytes of packs are stored under a cap of %d", total, packsTotalCap)
	}
	if stored[5] == 0 || stored[5] >= stored[0] {
		t.Fatalf("accounts stored %v packs: the share must shrink and a newcomer still find room", stored)
	}

	for _, owner := range owners {
		if err := w.eraser.Erase(t.Context(), owner.actor.Account); err != nil {
			t.Fatal(err)
		}
	}
	platformtest.Eventually(t, "the packs of the erased accounts are deleted", func() bool {
		for a := range owners {
			if _, err := w.getPack(packID(fmt.Sprintf("owner%d/0", a))); connect.CodeOf(err) != connect.CodeNotFound {
				return false
			}
		}
		return true
	})
	if got := w.putPacksUntilRefused(w.register("late"), "late"); got != stored[0] {
		t.Fatalf("a new account stored %d packs after every other was erased, the first one stored %d", got, stored[0])
	}
}
