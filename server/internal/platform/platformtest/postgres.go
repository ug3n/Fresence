// Package platformtest starts the dependencies of fresence-server for tests: Postgres in a reused
// container with a template database per migration set, NATS in-process, and the full fx app.
package platformtest

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io/fs"
	"log/slog"
	"net"
	"net/netip"
	"net/url"
	"os"
	"sync"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/moby/moby/api/types/container"
	"github.com/moby/moby/api/types/network"
	"github.com/testcontainers/testcontainers-go"
	tclog "github.com/testcontainers/testcontainers-go/log"
	"github.com/testcontainers/testcontainers-go/wait"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/migrations"
)

const (
	// Keep in step with the Postgres image of the production compose file.
	PostgresImage = "postgres:18-alpine"
	containerName = "fresence-test-pg"
	password      = "test"
	templateLock  = 7_310_002
)

var (
	adminOnce sync.Once
	adminDSN  string
	adminErr  error

	templates sync.Map
)

// Postgres returns the DSN of a fresh database with every migration of server/migrations applied,
// dropped when the test ends.
func Postgres(t *testing.T) string {
	t.Helper()
	name, _, err := Template(t.Context(), migrations.FS)
	if err != nil {
		t.Fatal(err)
	}
	return clone(t, name)
}

// EmptyPostgres returns the DSN of a fresh database with no migrations applied.
func EmptyPostgres(t *testing.T) string {
	t.Helper()
	return clone(t, "template0")
}

// Template returns the template database for the migration set, building it once per set across
// every test process; built reports whether this call built it.
func Template(ctx context.Context, fsys fs.FS) (name string, built bool, err error) {
	hash, err := hashFS(fsys)
	if err != nil {
		return "", false, err
	}
	name = "tmpl_" + hash
	if _, ok := templates.Load(name); ok {
		return name, false, nil
	}
	admin, err := Admin(ctx)
	if err != nil {
		return "", false, err
	}
	built, err = buildTemplate(ctx, admin, name, fsys)
	if err != nil {
		return "", false, err
	}
	templates.Store(name, true)
	return name, built, nil
}

// Admin returns the DSN of the maintenance database in the shared container, starting it if needed.
func Admin(ctx context.Context) (string, error) {
	adminOnce.Do(func() { adminDSN, adminErr = startContainer(context.WithoutCancel(ctx)) })
	return adminDSN, adminErr
}

// loopbackOnly publishes the container ports on 127.0.0.1: docker bypasses ufw, and the kept test containers carry fixed credentials.
func loopbackOnly(ports ...string) func(*container.HostConfig) {
	return func(hc *container.HostConfig) {
		hc.PortBindings = network.PortMap{}
		for _, p := range ports {
			hc.PortBindings[network.MustParsePort(p)] = []network.PortBinding{{HostIP: netip.MustParseAddr("127.0.0.1")}}
		}
	}
}

// Both containers outlive every session, so the reaper of testcontainers has nothing to remove, and on a loaded
// machine its own start fails the tests of the package.
var prepareContainers = sync.OnceFunc(func() {
	_ = os.Setenv("TESTCONTAINERS_RYUK_DISABLED", "true")
	tclog.SetDefault(tclog.NewNoopLogger())
})

func startContainer(ctx context.Context) (string, error) {
	prepareContainers()
	c, err := testcontainers.GenericContainer(ctx, testcontainers.GenericContainerRequest{
		Name:               containerName,
		Image:              PostgresImage,
		ExposedPorts:       []string{"5432/tcp"},
		HostConfigModifier: loopbackOnly("5432/tcp"),
		Env:                map[string]string{"POSTGRES_PASSWORD": password},
		Cmd:                []string{"postgres", "-c", "fsync=off", "-c", "synchronous_commit=off", "-c", "full_page_writes=off", "-c", "max_connections=1000"},
		Tmpfs:              map[string]string{"/var/lib/postgresql": "rw"},
		WaitingFor:         wait.ForListeningPort("5432/tcp").SkipInternalCheck(),
		// The reaper of a test of another repository must not match its labels.
		ConfigModifier: func(cfg *container.Config) {
			delete(cfg.Labels, "org.testcontainers.sessionId")
			delete(cfg.Labels, "org.testcontainers.reap")
		},
		Started: true,
		Logger:  tclog.NewNoopLogger(),
		Reuse:   true,
	})
	if err != nil {
		return "", fmt.Errorf("platformtest: Postgres tests need docker: %w", err)
	}
	host, err := c.Host(ctx)
	if err != nil {
		return "", fmt.Errorf("platformtest: container host: %w", err)
	}
	port, err := c.MappedPort(ctx, "5432/tcp")
	if err != nil {
		return "", fmt.Errorf("platformtest: container port: %w", err)
	}
	dsn := fmt.Sprintf("postgres://postgres:%s@%s/postgres?sslmode=disable", password, net.JoinHostPort(host, port.Port()))
	return dsn, waitReady(ctx, dsn)
}

func waitReady(ctx context.Context, dsn string) error {
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	for {
		conn, err := pgx.Connect(ctx, dsn)
		if err == nil {
			_ = conn.Close(ctx)
			return nil
		}
		select {
		case <-ctx.Done():
			return fmt.Errorf("platformtest: Postgres not ready: %w", err)
		case <-time.After(200 * time.Millisecond):
		}
	}
}

func hashFS(fsys fs.FS) (string, error) {
	h := sha256.New()
	err := fs.WalkDir(fsys, ".", func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return fmt.Errorf("walk %s: %w", path, err)
		}
		if d.IsDir() {
			return nil
		}
		data, err := fs.ReadFile(fsys, path)
		if err != nil {
			return fmt.Errorf("read %s: %w", path, err)
		}
		fmt.Fprintf(h, "%s\x00%d\x00", path, len(data))
		h.Write(data)
		return nil
	})
	if err != nil {
		return "", fmt.Errorf("platformtest: hash migrations: %w", err)
	}
	return hex.EncodeToString(h.Sum(nil))[:16], nil
}

func buildTemplate(ctx context.Context, admin, name string, fsys fs.FS) (bool, error) {
	conn, err := pgx.Connect(ctx, admin)
	if err != nil {
		return false, fmt.Errorf("platformtest: admin connect: %w", err)
	}
	defer conn.Close(context.WithoutCancel(ctx))
	if _, err := conn.Exec(ctx, "SELECT pg_advisory_lock($1)", templateLock); err != nil {
		return false, fmt.Errorf("platformtest: template lock: %w", err)
	}
	var exists bool
	if err := conn.QueryRow(ctx, "SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = $1)", name).Scan(&exists); err != nil {
		return false, fmt.Errorf("platformtest: template lookup: %w", err)
	}
	if exists {
		return false, nil
	}
	building := name + "_building"
	ident := pgx.Identifier{building}.Sanitize()
	if _, err := conn.Exec(ctx, "DROP DATABASE IF EXISTS "+ident); err != nil {
		return false, fmt.Errorf("platformtest: drop stale template: %w", err)
	}
	if _, err := conn.Exec(ctx, "CREATE DATABASE "+ident+" TEMPLATE template0"); err != nil {
		return false, fmt.Errorf("platformtest: create template: %w", err)
	}
	if err := migrate(ctx, withDatabase(admin, building), fsys); err != nil {
		return false, err
	}
	if _, err := conn.Exec(ctx, "ALTER DATABASE "+ident+" RENAME TO "+pgx.Identifier{name}.Sanitize()); err != nil {
		return false, fmt.Errorf("platformtest: publish template: %w", err)
	}
	if _, err := conn.Exec(ctx, "ALTER DATABASE "+pgx.Identifier{name}.Sanitize()+" IS_TEMPLATE true ALLOW_CONNECTIONS false"); err != nil {
		return false, fmt.Errorf("platformtest: mark template: %w", err)
	}
	return true, nil
}

func migrate(ctx context.Context, dsn string, fsys fs.FS) error {
	pool, err := pgxpool.New(ctx, dsn)
	if err != nil {
		return fmt.Errorf("platformtest: template pool: %w", err)
	}
	defer pool.Close()
	m := platform.NewMigrator(pool, platform.Migrations{FS: fsys}, slog.New(slog.DiscardHandler))
	if err := m.Up(ctx); err != nil {
		return fmt.Errorf("platformtest: migrate template: %w", err)
	}
	return nil
}

func clone(t *testing.T, template string) string {
	t.Helper()
	ctx := t.Context()
	admin, err := Admin(ctx)
	if err != nil {
		t.Fatal(err)
	}
	name := "test_" + rand.Text()[:16]
	ident := pgx.Identifier{name}.Sanitize()
	exec(t, admin, "CREATE DATABASE "+ident+" TEMPLATE "+pgx.Identifier{template}.Sanitize())
	t.Cleanup(func() { exec(t, admin, "DROP DATABASE "+ident+" WITH (FORCE)") })
	return withDatabase(admin, name)
}

// DropTemplate removes a template built by a test for its own migration set.
func DropTemplate(t *testing.T, name string) {
	t.Helper()
	admin, err := Admin(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	ident := pgx.Identifier{name}.Sanitize()
	exec(t, admin, "ALTER DATABASE "+ident+" IS_TEMPLATE false")
	exec(t, admin, "DROP DATABASE "+ident)
	templates.Delete(name)
}

func exec(t *testing.T, dsn, sql string) {
	t.Helper()
	ctx := context.WithoutCancel(t.Context())
	conn, err := pgx.Connect(ctx, dsn)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close(ctx)
	if _, err := conn.Exec(ctx, sql); err != nil {
		t.Fatalf("%s: %v", sql, err)
	}
}

func withDatabase(dsn, name string) string {
	u, _ := url.Parse(dsn)
	u.Path = "/" + name
	return u.String()
}
