package platform_test

import (
	"context"
	"errors"
	"slices"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/stdlib"
	"github.com/pressly/goose/v3"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/migrations"
)

var errUseCase = errors.New("use case failed")

func TestMigrationsGoDownAndUp(t *testing.T) {
	t.Parallel()
	db := stdlib.OpenDBFromPool(newPool(t, platformtest.Postgres(t)))
	t.Cleanup(func() { db.Close() })
	provider, err := goose.NewProvider(goose.DialectPostgres, db, migrations.FS,
		goose.WithTableName("platform.goose_db_version"), goose.WithDisableGlobalRegistry(true))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := provider.DownTo(t.Context(), 0); err != nil {
		t.Fatalf("down: %v", err)
	}
	if _, err := provider.Up(t.Context()); err != nil {
		t.Fatalf("up after down: %v", err)
	}
}

func TestLockXactSerializesOneKeyAndLeavesOthersAlone(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	tx := platform.NewTxManager(pool)
	subject := []byte("account")
	held, release := make(chan struct{}), make(chan struct{})
	done := make(chan error, 1)
	go func() {
		done <- tx.InTx(t.Context(), func(ctx context.Context) error {
			if err := platform.LockXact(ctx, pool, "rooms", "account", subject); err != nil {
				return err
			}
			close(held)
			<-release
			return nil
		})
	}()
	<-held

	lock := func(scope, what string, subject []byte) <-chan error {
		out := make(chan error, 1)
		go func() {
			out <- tx.InTx(t.Context(), func(ctx context.Context) error { return platform.LockXact(ctx, pool, scope, what, subject) })
		}()
		return out
	}
	for _, other := range []struct {
		scope, what string
		subject     []byte
	}{{"media", "account", subject}, {"rooms", "other", subject}, {"rooms", "account", []byte("another")}} {
		select {
		case err := <-lock(other.scope, other.what, other.subject):
			if err != nil {
				t.Fatalf("lock %s:%s:%s: %v", other.scope, other.what, other.subject, err)
			}
		case <-time.After(5 * time.Second):
			t.Fatalf("lock %s:%s:%s waited for another key", other.scope, other.what, other.subject)
		}
	}

	same := lock("rooms", "account", subject)
	select {
	case err := <-same:
		t.Fatalf("the same key was taken twice: %v", err)
	case <-time.After(300 * time.Millisecond):
	}
	close(release)
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	if err := <-same; err != nil {
		t.Fatalf("lock after release: %v", err)
	}
}

func TestInTxRollsBackOnError(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	scratchTable(t, pool)
	err := platform.NewTxManager(pool).InTx(t.Context(), func(ctx context.Context) error {
		if err := insert(ctx, pool, 1); err != nil {
			return err
		}
		if err := insert(ctx, pool, 2); err != nil {
			return err
		}
		return errUseCase
	})
	if !errors.Is(err, errUseCase) {
		t.Fatalf("got %v, want the use case error", err)
	}
	if got := scratchRows(t, pool); len(got) != 0 {
		t.Fatalf("rows %v survived a failed transaction", got)
	}
}

func TestInTxCommitsOnSuccess(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	scratchTable(t, pool)
	err := platform.NewTxManager(pool).InTx(t.Context(), func(ctx context.Context) error {
		if err := insert(ctx, pool, 1); err != nil {
			return err
		}
		return insert(ctx, pool, 2)
	})
	if err != nil {
		t.Fatal(err)
	}
	if got := scratchRows(t, pool); !slices.Equal(got, []int{1, 2}) {
		t.Fatalf("rows %v, want [1 2]", got)
	}
}

func TestNestedInTxJoinsOuter(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	scratchTable(t, pool)
	tx := platform.NewTxManager(pool)
	err := tx.InTx(t.Context(), func(ctx context.Context) error {
		if err := insert(ctx, pool, 1); err != nil {
			return err
		}
		if err := tx.InTx(ctx, func(ctx context.Context) error { return insert(ctx, pool, 2) }); err != nil {
			return err
		}
		if got := scratchRows(t, pool); len(got) != 0 {
			t.Errorf("nested write %v visible outside the transaction before commit", got)
		}
		return errUseCase
	})
	if !errors.Is(err, errUseCase) {
		t.Fatalf("got %v, want the use case error", err)
	}
	if got := scratchRows(t, pool); len(got) != 0 {
		t.Fatalf("nested write %v survived the outer rollback", got)
	}
}

func TestAfterCommitRunsOnlyWhenTheTransactionCommits(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	scratchTable(t, pool)
	if _, err := pool.Exec(t.Context(), "CREATE TABLE unique_at_commit (v int UNIQUE DEFERRABLE INITIALLY DEFERRED)"); err != nil {
		t.Fatal(err)
	}
	tx := platform.NewTxManager(pool)
	var ran []string
	hook := func(name string) func() { return func() { ran = append(ran, name) } }

	_ = tx.InTx(t.Context(), func(ctx context.Context) error {
		platform.AfterCommit(ctx, hook("rolled back"))
		return errUseCase
	})
	err := tx.InTx(t.Context(), func(ctx context.Context) error {
		platform.AfterCommit(ctx, hook("failed commit"))
		for range 2 {
			if _, err := platform.Querier(ctx, pool).Exec(ctx, "INSERT INTO unique_at_commit VALUES (1)"); err != nil {
				return err
			}
		}
		return nil
	})
	if err == nil {
		t.Fatal("a duplicate under a deferred constraint committed")
	}
	if len(ran) != 0 {
		t.Fatalf("hooks %v ran without a commit", ran)
	}

	err = tx.InTx(t.Context(), func(ctx context.Context) error {
		if err := tx.InTx(ctx, func(ctx context.Context) error {
			platform.AfterCommit(ctx, func() {
				if got := scratchRows(t, pool); !slices.Equal(got, []int{1}) {
					t.Errorf("rows %v at hook time, want the committed [1]", got)
				}
				ran = append(ran, "nested")
			})
			return nil
		}); err != nil {
			return err
		}
		if len(ran) != 0 {
			t.Errorf("hook %v ran before the outer commit", ran)
		}
		return insert(ctx, pool, 1)
	})
	if err != nil {
		t.Fatal(err)
	}
	if !slices.Equal(ran, []string{"nested"}) {
		t.Fatalf("hooks %v, want the nested one once", ran)
	}

	platform.AfterCommit(t.Context(), hook("outside"))
	if !slices.Equal(ran, []string{"nested", "outside"}) {
		t.Fatalf("hooks %v, want a hook outside a transaction to run at once", ran)
	}
}

func TestInTxRollsBackAndRepanics(t *testing.T) {
	t.Parallel()
	pool := newPool(t, platformtest.Postgres(t))
	scratchTable(t, pool)
	func() {
		defer func() {
			if r := recover(); r != "boom" {
				t.Errorf("recovered %v, want the original panic", r)
			}
		}()
		_ = platform.NewTxManager(pool).InTx(t.Context(), func(ctx context.Context) error {
			if err := insert(ctx, pool, 1); err != nil {
				return err
			}
			panic("boom")
		})
	}()
	if got := scratchRows(t, pool); len(got) != 0 {
		t.Fatalf("rows %v survived a panic", got)
	}
}
