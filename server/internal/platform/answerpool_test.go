package platform_test

import (
	"fmt"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	logPage  = 4 << 20
	welcomes = 8 << 20
)

func takeAnswer(t *testing.T, pool *platform.BodyPool, size int64, account string) *platform.BodyHold {
	t.Helper()
	h, ok := pool.Answer(size, account)
	if !ok {
		used, _ := pool.Holders()
		t.Fatalf("an answer of %d bytes of %s was refused with %d held", size, account, used)
	}
	return h
}

func expectNoRoom(t *testing.T, pool *platform.BodyPool, size int64, account string) {
	t.Helper()
	if _, ok := pool.Answer(size, account); ok {
		t.Fatalf("an answer of %d bytes of %s passed", size, account)
	}
}

func TestAnAccountHoldsAtMost8MiBOfAnswersOnAQuietServer(t *testing.T) {
	t.Parallel()
	pool := platform.NewAnswerPool()
	first := takeAnswer(t, pool, logPage, "a")
	takeAnswer(t, pool, logPage, "a")
	expectNoRoom(t, pool, 1<<20, "a")
	takeAnswer(t, pool, welcomes, "b")
	first.Leave()
	takeAnswer(t, pool, logPage, "a")
}

func TestPast16MiBOfAnswersAnAccountHoldsOneAtATime(t *testing.T) {
	t.Parallel()
	pool := platform.NewAnswerPool()
	takeAnswer(t, pool, welcomes, "a")
	takeAnswer(t, pool, welcomes, "b")
	takeAnswer(t, pool, logPage, "c")
	expectNoRoom(t, pool, 1<<20, "c")
	takeAnswer(t, pool, welcomes, "d")
}

func TestEightAccountsWithTheLargestAnswerFillThePool(t *testing.T) {
	t.Parallel()
	pool := platform.NewAnswerPool()
	held := make([]*platform.BodyHold, 8)
	for i := range held {
		held[i] = takeAnswer(t, pool, welcomes, fmt.Sprintf("a%d", i))
	}
	expectNoRoom(t, pool, 1<<20, "other")
	for _, h := range held {
		h.Leave()
	}
	if used, keys := pool.Holders(); used != 0 || keys != 0 {
		t.Fatalf("after all left %d bytes and %d keys stay", used, keys)
	}
}
