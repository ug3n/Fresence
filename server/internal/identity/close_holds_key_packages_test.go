package identity_test

import (
	"context"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/identity/internal/testkit"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type heldHook struct{ entered, release chan struct{} }

func (heldHook) AccountCreated(context.Context, []byte) error { return nil }

func (h heldHook) AccountGone(ctx context.Context, _ []byte) error {
	close(h.entered)
	select {
	case <-h.release:
		return nil
	case <-ctx.Done():
		return ctx.Err() //nolint:wrapcheck // a test hook
	}
}

func TestClosingAnAccountDoesNotHoldUpKeyPackagesOfOthers(t *testing.T) {
	t.Parallel()
	hook := heldHook{entered: make(chan struct{}), release: make(chan struct{})}
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()},
		fx.Provide(fx.Annotate(func() platform.AccountHook { return hook }, fx.ResultTags(`group:"account_hooks"`))))
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "anna-1")

	closed := make(chan error, 1)
	go func() { closed <- w.tryAppend(anna.chain, anna.phone, testkit.Close()) }()
	select {
	case <-hook.entered:
	case err := <-closed:
		t.Fatalf("the close ended before its hook: %v", err)
	}
	_, published := w.publish(bob.phoneTok, "bob-1")
	close(hook.release)

	if published != nil {
		t.Errorf("a publish of another account beside a held close: %v", published)
	}
	if err := <-closed; err != nil {
		t.Errorf("close: %v", err)
	}
}

func TestErasingAnAccountDoesNotHoldUpKeyPackagesOfOthers(t *testing.T) {
	t.Parallel()
	var eraser identity.AccountEraser
	w := newWorldOn(t, tuned(t, nil), &fakeClock{now: time.Now()}, fx.Populate(&eraser))
	anna, bob := w.pair("anna"), w.pair("bob")
	w.mustPublish(anna.phoneTok, "anna-1")

	conn, err := pgx.Connect(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close(context.Background()) })
	outbox, err := conn.Begin(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if _, err := outbox.Exec(t.Context(), "LOCK TABLE platform.outbox IN SHARE ROW EXCLUSIVE MODE"); err != nil {
		t.Fatal(err)
	}

	erased := make(chan error, 1)
	go func() { erased <- eraser.Erase(t.Context(), anna.account) }()
	watch, err := pgx.Connect(t.Context(), w.deps.DSN)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = watch.Close(context.Background()) })
	platformtest.Eventually(t, "the erase waiting for the outbox", func() bool {
		var waiting bool
		err := watch.QueryRow(t.Context(), `SELECT EXISTS (SELECT 1 FROM pg_locks l JOIN pg_stat_activity a USING (pid)
			WHERE l.relation = 'platform.outbox'::regclass AND NOT l.granted AND a.query LIKE '%INSERT INTO platform.outbox%')`).Scan(&waiting)
		return err == nil && waiting
	})
	_, published := w.publish(bob.phoneTok, "bob-1")
	if err := outbox.Rollback(t.Context()); err != nil {
		t.Fatal(err)
	}

	if published != nil {
		t.Errorf("a publish of another account beside a held erase: %v", published)
	}
	if err := <-erased; err != nil {
		t.Errorf("erase: %v", err)
	}
}
