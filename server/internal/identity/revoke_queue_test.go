package identity_test

import (
	"context"
	"sync"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestAStolenDeviceCannotHoldOffItsOwnRevocation(t *testing.T) {
	t.Parallel()
	var directory identity.DeviceDirectory
	var tx platform.TxManager
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&directory, &tx))
	owner, stolen := testkit.NewDevice("owner"), testkit.NewDevice("stolen")
	c := testkit.NewChain(t)
	id := w.create(c, owner)
	w.mustAppend(c, owner, testkit.AddDevice(stolen))
	pool, err := pgxpool.New(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	waiting := func() int {
		var n int
		err := pool.QueryRow(t.Context(), "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'").Scan(&n)
		if err != nil {
			t.Error(err)
		}
		return n
	}

	var calls sync.WaitGroup
	call := func(inside func(active bool)) {
		calls.Go(func() {
			err := tx.InTx(t.Context(), func(ctx context.Context) error {
				_, active, err := directory.DeviceActive(ctx, id, stolen.ID())
				if err == nil {
					inside(active)
				}
				return err
			})
			if err != nil {
				t.Error(err)
			}
		})
	}
	holding, release := make(chan struct{}), make(chan struct{})
	finish := sync.OnceFunc(func() { close(release) })
	defer finish()
	call(func(bool) {
		close(holding)
		<-release
	})
	<-holding

	revoke := c.Sign(owner, testkit.Revoke(stolen))
	revoked := make(chan error, 1)
	go func() { revoked <- w.send(c, revoke) }()
	platformtest.Eventually(t, "the revocation to wait", func() bool { return waiting() == 1 })
	later := make(chan bool, 1)
	call(func(active bool) { later <- active })
	platformtest.Eventually(t, "the later call to answer or wait", func() bool { return len(later) == 1 || waiting() == 2 })
	finish()

	if err := <-revoked; err != nil {
		t.Fatalf("revoke: %v", err)
	}
	calls.Wait()
	if <-later {
		t.Fatal("a later call of the stolen device went ahead of its own revocation")
	}
}
