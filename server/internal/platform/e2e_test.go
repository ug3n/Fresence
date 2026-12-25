package platform_test

import (
	"context"
	"slices"
	"testing"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/wrapperspb"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func consumerModule() fx.Option {
	return platform.ProvideSubscriber(func(pool *pgxpool.Pool) platform.Subscription {
		return platform.Subscription{Name: "consumer", Subject: testSubject, Handle: func(ctx context.Context, payload []byte) error {
			v := &wrapperspb.Int64Value{}
			if err := proto.Unmarshal(payload, v); err != nil {
				return err
			}
			_, err := platform.Querier(ctx, pool).Exec(ctx, "INSERT INTO consumed VALUES ($1)", v.GetValue())
			return err
		}}
	})
}

func TestEventReachesConsumerOnceAcrossRelayRestart(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	pool := newPool(t, deps.DSN)
	scratchTable(t, pool)
	if _, err := pool.Exec(t.Context(), "CREATE TABLE consumed (v bigint)"); err != nil {
		t.Fatal(err)
	}
	e := &busEnv{pool: pool}
	if _, err := platformtest.Start(t, deps, fx.Populate(&e.tx, &e.outbox)); err != nil {
		t.Fatal(err)
	}
	relayApp, err := platformtest.Start(t, deps, consumerModule())
	if err != nil {
		t.Fatal(err)
	}

	var want []int64
	for v := range int64(40) {
		if v == 20 {
			if err := relayApp.Stop(); err != nil {
				t.Fatal(err)
			}
			if _, err := platformtest.Start(t, deps, consumerModule()); err != nil {
				t.Fatal(err)
			}
		}
		if err := e.emit(t.Context(), v); err != nil {
			t.Fatal(err)
		}
		want = append(want, v)
	}
	platformtest.Eventually(t, "every event consumed", func() bool { return len(e.consumed(t)) >= len(want) })
	settle()
	if got := e.consumed(t); !slices.Equal(got, want) {
		t.Fatalf("consumed %v, want each of %v once", got, want)
	}
}
