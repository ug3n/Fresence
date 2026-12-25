package platform

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"io/fs"
	"log/slog"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/jackc/pgx/v5/stdlib"
	"github.com/pressly/goose/v3"
	"github.com/pressly/goose/v3/lock"
)

const (
	versionTable  = "platform.goose_db_version"
	schemaLockKey = 7_310_000
)

type Migrations struct {
	FS fs.FS
}

type Migrator struct {
	pool       *pgxpool.Pool
	migrations fs.FS
	log        *slog.Logger
}

func NewMigrator(pool *pgxpool.Pool, m Migrations, log *slog.Logger) *Migrator {
	return &Migrator{pool: pool, migrations: m.FS, log: log}
}

func (m *Migrator) Up(ctx context.Context) error {
	db := stdlib.OpenDB(*unlimited(m.pool))
	defer db.Close()
	if err := createSchema(ctx, db); err != nil {
		return err
	}
	locker, err := lock.NewPostgresSessionLocker(lock.WithLockTimeout(1, 300))
	if err != nil {
		return fmt.Errorf("migration lock: %w", err)
	}
	provider, err := goose.NewProvider(goose.DialectPostgres, db, m.migrations,
		goose.WithSessionLocker(locker), goose.WithTableName(versionTable), goose.WithDisableGlobalRegistry(true))
	if err != nil {
		return fmt.Errorf("migrations: %w", err)
	}
	results, err := provider.Up(ctx)
	if partial := (*goose.PartialError)(nil); errors.As(err, &partial) {
		m.log.ErrorContext(ctx, "db_migration_failed", "version", partial.Failed.Source.Version, "error", partial.Err.Error())
		return fmt.Errorf("migration %d: %w", partial.Failed.Source.Version, partial.Err)
	}
	if err != nil {
		return fmt.Errorf("migrate: %w", err)
	}
	for _, r := range results {
		m.log.InfoContext(ctx, "db_migration_applied", "version", r.Source.Version, "duration_ms", r.Duration.Milliseconds())
	}
	return m.checkAhead(ctx, provider)
}

// createSchema makes the schema goose keeps its version table in; goose does not create it.
// CREATE SCHEMA IF NOT EXISTS still fails when two instances race, hence the lock.
func createSchema(ctx context.Context, db *sql.DB) error {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return fmt.Errorf("create schema platform: %w", err)
	}
	defer func() { _ = tx.Rollback() }()
	if _, err := tx.ExecContext(ctx, "SELECT pg_advisory_xact_lock($1)", schemaLockKey); err != nil {
		return fmt.Errorf("create schema platform: %w", err)
	}
	if _, err := tx.ExecContext(ctx, "CREATE SCHEMA IF NOT EXISTS platform"); err != nil {
		return fmt.Errorf("create schema platform: %w", err)
	}
	if err := tx.Commit(); err != nil {
		return fmt.Errorf("create schema platform: %w", err)
	}
	return nil
}

func (m *Migrator) checkAhead(ctx context.Context, provider *goose.Provider) error {
	dbVersion, err := provider.GetDBVersion(ctx)
	if err != nil {
		return fmt.Errorf("schema version: %w", err)
	}
	var buildVersion int64
	for _, s := range provider.ListSources() {
		buildVersion = max(buildVersion, s.Version)
	}
	if dbVersion > buildVersion {
		m.log.WarnContext(ctx, "db_schema_ahead", "db_version", dbVersion, "build_version", buildVersion)
	}
	return nil
}
