package infrastructure_test

import (
	"context"
	"errors"
	"log/slog"
	"sync"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	tus "github.com/tus/tusd/v2/pkg/handler"

	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func newPool(t *testing.T, dsn string) *pgxpool.Pool {
	t.Helper()
	pool, err := pgxpool.New(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	return pool
}

func newLocker(t *testing.T, dsn string) *infrastructure.Locker {
	t.Helper()
	return infrastructure.NewLocker(newPool(t, dsn), slog.New(slog.DiscardHandler))
}

func lockOf(t *testing.T, l *infrastructure.Locker, id string) tus.Lock {
	t.Helper()
	lock, err := l.NewLock(id)
	if err != nil {
		t.Fatal(err)
	}
	return lock
}

func TestLockSerializesReplicasOnOneUpload(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	replica1, replica2 := newLocker(t, dsn), newLocker(t, dsn)

	held := lockOf(t, replica1, "upload-a")
	if err := held.Lock(t.Context(), func() {}); err != nil {
		t.Fatal(err)
	}

	short, cancel := context.WithTimeout(t.Context(), 200*time.Millisecond)
	defer cancel()
	if err := lockOf(t, replica2, "upload-a").Lock(short, func() {}); !errors.Is(err, tus.ErrFileLocked) {
		t.Fatalf("a second replica on a held upload: got %v, want ErrFileLocked", err)
	}
	other := lockOf(t, replica2, "upload-b")
	if err := other.Lock(t.Context(), func() {}); err != nil {
		t.Fatalf("another upload must not wait: %v", err)
	}
	if err := other.Unlock(); err != nil {
		t.Fatal(err)
	}

	waiter := lockOf(t, replica2, "upload-a")
	acquired := make(chan error, 1)
	go func() { acquired <- waiter.Lock(t.Context(), func() {}) }()
	select {
	case err := <-acquired:
		t.Fatalf("acquired while held: %v", err)
	case <-time.After(150 * time.Millisecond):
	}
	if err := held.Unlock(); err != nil {
		t.Fatal(err)
	}
	if err := <-acquired; err != nil {
		t.Fatalf("after unlock: %v", err)
	}
	if err := waiter.Unlock(); err != nil {
		t.Fatal(err)
	}
}

func TestHeldLockKeepsNoConnection(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	pool, err := pgxpool.New(t.Context(), dsn+"&pool_max_conns=1")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	locker := infrastructure.NewLocker(pool, slog.New(slog.DiscardHandler))

	var held []tus.Lock
	for _, id := range []string{"a", "b", "c"} {
		lock := lockOf(t, locker, id)
		if err := lock.Lock(t.Context(), func() {}); err != nil {
			t.Fatal(err)
		}
		held = append(held, lock)
	}
	short, cancel := context.WithTimeout(t.Context(), 2*time.Second)
	defer cancel()
	if _, err := pool.Exec(short, "SELECT 1"); err != nil {
		t.Fatalf("three held locks starve a pool of one connection: %v", err)
	}
	for _, lock := range held {
		if err := lock.Unlock(); err != nil {
			t.Fatal(err)
		}
	}
}

func TestLeaseOfALostHolderExpires(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	crashing := newPool(t, dsn)
	holder := infrastructure.NewLocker(crashing, slog.New(slog.DiscardHandler)).WithLease(300 * time.Millisecond)
	survivor := newLocker(t, dsn).WithLease(300 * time.Millisecond)

	if err := lockOf(t, holder, "upload-a").Lock(t.Context(), func() {}); err != nil {
		t.Fatal(err)
	}
	crashing.Close()

	took, cancel := context.WithTimeout(t.Context(), 3*time.Second)
	defer cancel()
	if err := lockOf(t, survivor, "upload-a").Lock(took, func() {}); err != nil {
		t.Fatalf("a lease whose holder is gone must expire: %v", err)
	}
}

func TestHolderRenewsItsLease(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	holder := newLocker(t, dsn).WithLease(300 * time.Millisecond)
	waiter := newLocker(t, dsn).WithLease(300 * time.Millisecond)

	held := lockOf(t, holder, "upload-a")
	if err := held.Lock(t.Context(), func() {}); err != nil {
		t.Fatal(err)
	}
	short, cancel := context.WithTimeout(t.Context(), 1500*time.Millisecond)
	defer cancel()
	if err := lockOf(t, waiter, "upload-a").Lock(short, func() {}); !errors.Is(err, tus.ErrFileLocked) {
		t.Fatalf("a lock held for 5 lease lifetimes: got %v, want ErrFileLocked", err)
	}
	if err := held.Unlock(); err != nil {
		t.Fatal(err)
	}
}

func TestWaiterAsksTheHolderToRelease(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	holder := newLocker(t, dsn).WithLease(300 * time.Millisecond)
	waiter := newLocker(t, dsn)

	released := make(chan struct{})
	var once sync.Once
	held := lockOf(t, holder, "upload-a")
	if err := held.Lock(t.Context(), func() { once.Do(func() { close(released) }) }); err != nil {
		t.Fatal(err)
	}

	next := lockOf(t, waiter, "upload-a")
	acquired := make(chan error, 1)
	go func() { acquired <- next.Lock(t.Context(), func() {}) }()
	select {
	case <-released:
	case <-time.After(3 * time.Second):
		t.Fatal("the holder was not asked to release")
	}
	if err := held.Unlock(); err != nil {
		t.Fatal(err)
	}
	if err := <-acquired; err != nil {
		t.Fatalf("the waiter after the release: %v", err)
	}
	if err := next.Unlock(); err != nil {
		t.Fatal(err)
	}
}

func TestTryLockSkipsAHeldUpload(t *testing.T) {
	t.Parallel()
	dsn := platformtest.Postgres(t)
	locker := newLocker(t, dsn)

	held := lockOf(t, locker, "6162+multipart")
	if err := held.Lock(t.Context(), func() {}); err != nil {
		t.Fatal(err)
	}
	if _, ok, err := locker.TryLock(t.Context(), []byte("ab")); err != nil || ok {
		t.Fatalf("a held upload: ok %v, err %v, want skipped", ok, err)
	}
	if err := held.Unlock(); err != nil {
		t.Fatal(err)
	}
	unlock, ok, err := locker.TryLock(t.Context(), []byte("ab"))
	if err != nil || !ok {
		t.Fatalf("a free upload: ok %v, err %v", ok, err)
	}
	if err := unlock(); err != nil {
		t.Fatal(err)
	}
}
