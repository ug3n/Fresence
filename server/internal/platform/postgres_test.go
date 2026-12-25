package platform_test

import (
	"context"
	"errors"
	"fmt"
	"io/fs"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"testing/fstest"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/migrations"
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

func scratchTable(t *testing.T, pool *pgxpool.Pool) {
	t.Helper()
	if _, err := pool.Exec(t.Context(), "CREATE TABLE scratch (v int)"); err != nil {
		t.Fatal(err)
	}
}

func scratchRows(t *testing.T, pool *pgxpool.Pool) []int {
	t.Helper()
	rows, err := pool.Query(t.Context(), "SELECT v FROM scratch ORDER BY v")
	if err != nil {
		t.Fatal(err)
	}
	var out []int
	for rows.Next() {
		var v int
		if err := rows.Scan(&v); err != nil {
			t.Fatal(err)
		}
		out = append(out, v)
	}
	if err := rows.Err(); err != nil {
		t.Fatal(err)
	}
	return out
}

func insert(ctx context.Context, pool *pgxpool.Pool, v int) error {
	_, err := platform.Querier(ctx, pool).Exec(ctx, "INSERT INTO scratch VALUES ($1)", v)
	return err
}

// withMigration is the production migration set plus extra files.
func withMigration(t *testing.T, files map[string]string) platform.Migrations {
	t.Helper()
	set := fstest.MapFS{}
	entries, err := fs.ReadDir(migrations.FS, ".")
	if err != nil {
		t.Fatal(err)
	}
	for _, e := range entries {
		data, err := fs.ReadFile(migrations.FS, e.Name())
		if err != nil {
			t.Fatal(err)
		}
		set[e.Name()] = &fstest.MapFile{Data: data}
	}
	for name, sql := range files {
		set[name] = &fstest.MapFile{Data: []byte(sql)}
	}
	return platform.Migrations{FS: set}
}

// embeddedVersions lists the versions of the migrations the server ships.
func embeddedVersions(t *testing.T) []int64 {
	t.Helper()
	entries, err := fs.ReadDir(migrations.FS, ".")
	if err != nil {
		t.Fatal(err)
	}
	var out []int64
	for _, e := range entries {
		prefix, _, ok := strings.Cut(e.Name(), "_")
		v, err := strconv.ParseInt(prefix, 10, 64)
		if !ok || err != nil {
			continue
		}
		out = append(out, v)
	}
	slices.Sort(out)
	return out
}

func nextVersion(t *testing.T) int64 {
	t.Helper()
	versions := embeddedVersions(t)
	return versions[len(versions)-1] + 1
}

func appliedVersions(t *testing.T, dsn string) []int64 {
	t.Helper()
	rows, err := newPool(t, dsn).Query(t.Context(), "SELECT version_id FROM platform.goose_db_version WHERE version_id > 0 ORDER BY id")
	if err != nil {
		t.Fatal(err)
	}
	var out []int64
	for rows.Next() {
		var v int64
		if err := rows.Scan(&v); err != nil {
			t.Fatal(err)
		}
		out = append(out, v)
	}
	return out
}

func TestStartupFailsNamingUnreachableDatabase(t *testing.T) {
	t.Parallel()
	app := fx.New(platform.Module, fx.NopLogger, fx.Replace(platform.Config{
		Addr: "127.0.0.1:0", DSN: "postgres://u:p@127.0.0.1:1/fresence", NATSURL: "nats://127.0.0.1:1",
	}))
	err := app.Start(t.Context())
	if err == nil || !strings.Contains(err.Error(), "postgres 127.0.0.1:1") {
		t.Fatalf("got %v, want an error naming the database host", err)
	}
}

func TestFreshDatabaseIsMigratedBeforeListening(t *testing.T) {
	t.Parallel()
	deps := platformtest.Deps{DSN: platformtest.EmptyPostgres(t), NATS: platformtest.NATS(t)}
	app, err := platformtest.Start(t, deps)
	if err != nil {
		t.Fatal(err)
	}
	if got, want := appliedVersions(t, deps.DSN), embeddedVersions(t); !slices.Equal(got, want) {
		t.Fatalf("applied versions %v, want %v", got, want)
	}
	msgs := app.Logs.Messages()
	applied, listening := slices.Index(msgs, "db_migration_applied"), slices.Index(msgs, "http_server_started")
	if applied < 0 || listening < applied {
		t.Fatalf("log order %v, want db_migration_applied before http_server_started", msgs)
	}
}

func TestCurrentDatabaseRunsNoMigration(t *testing.T) {
	t.Parallel()
	app, err := platformtest.Start(t, platformtest.NewDeps(t))
	if err != nil {
		t.Fatal(err)
	}
	if got := app.Logs.Lines("db_migration_applied"); len(got) != 0 {
		t.Fatalf("migrations ran on a current database: %v", got)
	}
	if len(app.Logs.Lines("http_server_started")) != 1 {
		t.Fatal("server is not listening")
	}
}

func TestBrokenMigrationStopsStartup(t *testing.T) {
	t.Parallel()
	deps := platformtest.Deps{DSN: platformtest.EmptyPostgres(t), NATS: platformtest.NATS(t)}
	broken := nextVersion(t)
	app, err := platformtest.Start(t, deps,
		fx.Replace(withMigration(t, map[string]string{
			fmt.Sprintf("%05d_broken.sql", broken): "-- +goose Up\nCREATE TABLE platform.outbox (id int);\n",
		})),
	)
	if err == nil || !strings.Contains(err.Error(), fmt.Sprintf("migration %d", broken)) {
		t.Fatalf("got %v, want an error naming migration %d", err, broken)
	}
	failed := app.Logs.Lines("db_migration_failed")
	if len(failed) != 1 || failed[0]["version"] != float64(broken) {
		t.Fatalf("db_migration_failed lines %v, want one naming version %d", failed, broken)
	}
	if len(app.Logs.Lines("http_server_started")) != 0 {
		t.Fatal("listener opened after a failed migration")
	}
	if got, want := appliedVersions(t, deps.DSN), embeddedVersions(t); !slices.Equal(got, want) {
		t.Fatalf("applied versions %v, want only %v before the broken one", got, want)
	}
}

func TestTwoInstancesApplyEachMigrationOnce(t *testing.T) {
	t.Parallel()
	deps := platformtest.Deps{DSN: platformtest.EmptyPostgres(t), NATS: platformtest.NATS(t)}
	var wg sync.WaitGroup
	errs := make([]error, 2)
	for i := range errs {
		wg.Go(func() { _, errs[i] = platformtest.Start(t, deps) })
	}
	wg.Wait()
	if err := errors.Join(errs...); err != nil {
		t.Fatal(err)
	}
	if got, want := appliedVersions(t, deps.DSN), embeddedVersions(t); !slices.Equal(got, want) {
		t.Fatalf("applied versions %v, want %v once", got, want)
	}
}

func TestOlderBuildStartsOnNewerSchema(t *testing.T) {
	t.Parallel()
	deps := platformtest.NewDeps(t)
	build := nextVersion(t) - 1
	newer := withMigration(t, map[string]string{
		fmt.Sprintf("%05d_platform_extra.sql", build+1): "-- +goose Up\nCREATE TABLE platform.extra (id int);\n",
	})
	if _, err := platformtest.Start(t, deps, fx.Replace(newer)); err != nil {
		t.Fatal(err)
	}
	older, err := platformtest.Start(t, deps)
	if err != nil {
		t.Fatal(err)
	}
	ahead := older.Logs.Lines("db_schema_ahead")
	if len(ahead) != 1 || ahead[0]["db_version"] != float64(build+1) || ahead[0]["build_version"] != float64(build) {
		t.Fatalf("db_schema_ahead lines %v, want db_version %d and build_version %d", ahead, build+1, build)
	}
}
