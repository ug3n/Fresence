package identity_test

import (
	"bytes"
	"sync"
	"testing"

	"github.com/jackc/pgx/v5"

	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
)

func (w *world) scan(sql string, into any) {
	w.t.Helper()
	conn, err := pgx.Connect(w.t.Context(), w.deps.DSN)
	if err != nil {
		w.t.Fatal(err)
	}
	defer conn.Close(w.t.Context())
	if err := conn.QueryRow(w.t.Context(), sql).Scan(into); err != nil {
		w.t.Fatal(err)
	}
}

func TestParallelPublishesOfOneDeviceStayWithinItsKeyPackageStock(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	owner := testkit.NewDevice("owner")
	chain := testkit.NewChain(t)
	account := w.create(chain, owner)
	// The share of a one-device account equals the stock of a device and would hide the race.
	w.mustAppend(chain, owner, testkit.AddDevice(testkit.NewDevice("second")))
	token := w.token(owner, account)
	batch := make([][]byte, 64)
	for i := range batch {
		batch[i] = bytes.Repeat([]byte{byte(i)}, 1280)
	}
	var wg sync.WaitGroup
	start := make(chan struct{})
	for range 24 {
		wg.Go(func() {
			<-start
			_, _ = w.accounts.PublishKeyPackages(w.as(token), &identityv1.PublishKeyPackagesRequest{KeyPackages: batch})
		})
	}
	close(start)
	wg.Wait()
	var held int64
	w.scan("SELECT count(*) FROM identity.key_packages", &held)
	if held > 128 {
		t.Fatalf("one device holds %d KeyPackages after parallel publishes, the limit is 128", held)
	}
}
