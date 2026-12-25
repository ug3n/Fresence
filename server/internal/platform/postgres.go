package platform

import (
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"math"

	"github.com/exaring/otelpgx"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
	metricnoop "go.opentelemetry.io/otel/metric/noop"
	"go.opentelemetry.io/otel/trace"
)

var ErrNoTx = errors.New("no transaction in context")

// DBTX is what sqlc-generated New accepts: a pool or a transaction.
type DBTX interface {
	Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error)
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

// requestScopedTracer traces only queries that run under an active span, so the relay's polling
// does not open a trace per query. A query it skipped leaves the context as it was, which the
// end hook must not close.
type requestScopedTracer struct{ *otelpgx.Tracer }

type queryTracedKey struct{}

func (t requestScopedTracer) TraceQueryStart(ctx context.Context, conn *pgx.Conn, data pgx.TraceQueryStartData) context.Context {
	if !trace.SpanContextFromContext(ctx).IsValid() {
		return ctx
	}
	return context.WithValue(t.Tracer.TraceQueryStart(ctx, conn, data), queryTracedKey{}, true)
}

func (t requestScopedTracer) TraceQueryEnd(ctx context.Context, conn *pgx.Conn, data pgx.TraceQueryEndData) {
	if ctx.Value(queryTracedKey{}) != nil {
		t.Tracer.TraceQueryEnd(ctx, conn, data)
	}
}

// Statement and lock limits are the app timeouts of strong_migrations, the idle transaction limit is the default
// of GitLab Omnibus. A DSN that names one of them keeps its own value.
var sessionLimits = map[string]string{
	"statement_timeout":                   "15s",
	"lock_timeout":                        "10s",
	"idle_in_transaction_session_timeout": "60s",
}

// unlimited is a pool's connection without sessionLimits, for work that may rightly run or wait long.
func unlimited(pool *pgxpool.Pool) *pgx.ConnConfig {
	cfg := pool.Config().ConnConfig
	for name := range sessionLimits {
		cfg.RuntimeParams[name] = "0"
	}
	return cfg
}

func NewPool(cfg Config, tp trace.TracerProvider) (*pgxpool.Pool, error) {
	if err := cfg.validDSN(); err != nil {
		return nil, err
	}
	pcfg, err := pgxpool.ParseConfig(cfg.DSN)
	if err != nil {
		return nil, fmt.Errorf("FRESENCE_DSN: %w", err)
	}
	if cfg.DBMaxConns > 0 {
		pcfg.MaxConns = int32(min(cfg.DBMaxConns, math.MaxInt32)) //nolint:gosec // clamped above
	}
	for name, limit := range sessionLimits {
		if _, named := pcfg.ConnConfig.RuntimeParams[name]; !named {
			pcfg.ConnConfig.RuntimeParams[name] = limit
		}
	}
	pcfg.ConnConfig.Tracer = requestScopedTracer{otelpgx.NewTracer(
		otelpgx.WithTracerProvider(tp),
		otelpgx.WithDisableAcquireTracer(),
		otelpgx.WithMeterProvider(metricnoop.NewMeterProvider()),
	)}
	pool, err := pgxpool.NewWithConfig(context.Background(), pcfg)
	if err != nil {
		return nil, fmt.Errorf("postgres pool: %w", err)
	}
	return pool, nil
}

func PingPool(ctx context.Context, pool *pgxpool.Pool) error {
	if err := pool.Ping(ctx); err != nil {
		c := pool.Config().ConnConfig
		return fmt.Errorf("postgres %s:%d: %w", c.Host, c.Port, err)
	}
	return nil
}

type TxManager interface {
	// InTx runs fn in a transaction carried by its ctx; a nested call joins the outer one.
	InTx(ctx context.Context, fn func(ctx context.Context) error) error
}

type txKey struct{}

type pgTxManager struct {
	pool *pgxpool.Pool
}

func NewTxManager(pool *pgxpool.Pool) TxManager {
	return pgTxManager{pool: pool}
}

func (m pgTxManager) InTx(ctx context.Context, fn func(ctx context.Context) error) (err error) {
	if _, ok := txFrom(ctx); ok {
		return fn(ctx)
	}
	tx, err := m.pool.Begin(ctx)
	if err != nil {
		return fmt.Errorf("begin: %w", err)
	}
	defer func() {
		if r := recover(); r != nil {
			_ = tx.Rollback(context.WithoutCancel(ctx))
			panic(r)
		}
		if err != nil {
			err = errors.Join(err, ignoreClosed(tx.Rollback(context.WithoutCancel(ctx))))
		}
	}()
	var hooks commitHooks
	txCtx := context.WithValue(context.WithValue(ctx, txKey{}, tx), hooksKey{}, &hooks)
	if err := fn(txCtx); err != nil {
		return err
	}
	if err := tx.Commit(ctx); err != nil {
		return fmt.Errorf("commit: %w", err)
	}
	for _, hook := range hooks {
		hook()
	}
	return nil
}

type hooksKey struct{}

type commitHooks []func()

// AfterCommit runs fn once the transaction of ctx has committed, never when it rolls back; outside a
// transaction it runs fn at once. Use it for effects that must not outlive a failed commit, such as a counter.
func AfterCommit(ctx context.Context, fn func()) {
	hooks, ok := ctx.Value(hooksKey{}).(*commitHooks)
	if !ok {
		fn()
		return
	}
	*hooks = append(*hooks, fn)
}

func ignoreClosed(err error) error {
	if errors.Is(err, pgx.ErrTxClosed) {
		return nil
	}
	return err
}

func txFrom(ctx context.Context) (pgx.Tx, bool) {
	tx, ok := ctx.Value(txKey{}).(pgx.Tx)
	return tx, ok
}

// LockXact takes the advisory lock named "<scope>:<what>:<hex subject>" until the transaction of ctx
// ends; a context names its locks by its own scope, so two contexts never share a key.
func LockXact(ctx context.Context, pool *pgxpool.Pool, scope, what string, subject []byte) error {
	return lockXact(ctx, pool, "SELECT pg_advisory_xact_lock(hashtextextended($1, 0))", scope, what, subject)
}

// LockXactShared is LockXact held together with other shared holders. A waiting LockXact goes before later
// shared callers.
func LockXactShared(ctx context.Context, pool *pgxpool.Pool, scope, what string, subject []byte) error {
	return lockXact(ctx, pool, "SELECT pg_advisory_xact_lock_shared(hashtextextended($1, 0))", scope, what, subject)
}

// PassLock waits until LockXact would be granted and holds nothing afterwards: every transaction that held the lock
// shared before the call has ended. The savepoint gives the lock back while the transaction of ctx goes on.
func PassLock(ctx context.Context, pool *pgxpool.Pool, scope, what string, subject []byte) error {
	begin := pool.Begin
	if tx, ok := txFrom(ctx); ok {
		begin = tx.Begin
	}
	savepoint, err := begin(ctx)
	if err != nil {
		return fmt.Errorf("savepoint: %w", err)
	}
	err = LockXact(context.WithValue(ctx, txKey{}, savepoint), pool, scope, what, subject)
	if rollback := savepoint.Rollback(ctx); err == nil && rollback != nil {
		return fmt.Errorf("give back advisory lock: %w", rollback)
	}
	return err
}

func lockXact(ctx context.Context, pool *pgxpool.Pool, lock, scope, what string, subject []byte) error {
	key := scope + ":" + what + ":" + hex.EncodeToString(subject)
	if _, err := Querier(ctx, pool).Exec(ctx, lock, key); err != nil {
		return fmt.Errorf("advisory lock %s: %w", key, err)
	}
	return nil
}

// Querier returns the transaction of ctx, or the pool outside InTx.
func Querier(ctx context.Context, pool *pgxpool.Pool) DBTX {
	if tx, ok := txFrom(ctx); ok {
		return tx
	}
	return pool
}
