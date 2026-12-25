package platformtest_test

import (
	"crypto/rand"
	"fmt"
	"os"
	"os/exec"
	"strings"
	"sync"
	"testing"
	"testing/fstest"

	"github.com/jackc/pgx/v5"
	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const saltEnv = "PLATFORMTEST_TEMPLATE_SALT"

func migrationSet(salt string) fstest.MapFS {
	return fstest.MapFS{"00001_scratch.sql": {Data: []byte(
		"-- +goose Up\nCREATE TABLE scratch (id int); -- " + salt + "\n-- +goose Down\nDROP TABLE scratch;\n",
	)}}
}

func connect(t *testing.T, dsn string) *pgx.Conn {
	t.Helper()
	conn, err := pgx.Connect(t.Context(), dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close(t.Context()) })
	return conn
}

func TestDatabasesAreIsolated(t *testing.T) {
	t.Parallel()
	a, b := connect(t, platformtest.Postgres(t)), connect(t, platformtest.Postgres(t))
	if _, err := a.Exec(t.Context(), "CREATE TABLE only_in_a (id int)"); err != nil {
		t.Fatal(err)
	}
	var exists bool
	if err := b.QueryRow(t.Context(), "SELECT to_regclass('only_in_a') IS NOT NULL").Scan(&exists); err != nil {
		t.Fatal(err)
	}
	if exists {
		t.Fatal("a table created in one test database is visible in another")
	}
	var migrated bool
	if err := b.QueryRow(t.Context(), "SELECT to_regclass('platform.outbox') IS NOT NULL").Scan(&migrated); err != nil {
		t.Fatal(err)
	}
	if !migrated {
		t.Fatal("test database has no migrations applied")
	}
}

// TestTemplateProcess is the body each process of TestTemplateBuiltOnceAcrossProcesses runs.
func TestTemplateProcess(t *testing.T) {
	t.Parallel()
	salt := os.Getenv(saltEnv)
	if salt == "" {
		t.Skip("run by TestTemplateBuiltOnceAcrossProcesses")
	}
	_, built, err := platformtest.Template(t.Context(), migrationSet(salt))
	if err != nil {
		t.Fatal(err)
	}
	fmt.Printf("built=%v\n", built)
}

func TestTemplateBuiltOnceAcrossProcesses(t *testing.T) {
	t.Parallel()
	salt := rand.Text()
	const processes = 8
	outputs := make([]string, processes)
	var wg sync.WaitGroup
	for i := range processes {
		wg.Go(func() {
			cmd := exec.CommandContext(t.Context(), os.Args[0], "-test.run=^TestTemplateProcess$", "-test.v")
			cmd.Env = append(os.Environ(), saltEnv+"="+salt)
			out, err := cmd.CombinedOutput()
			if err != nil {
				t.Errorf("process %d: %v\n%s", i, err, out)
			}
			outputs[i] = string(out)
		})
	}
	wg.Wait()
	name, _, err := platformtest.Template(t.Context(), migrationSet(salt))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { platformtest.DropTemplate(t, name) })
	if got := strings.Count(strings.Join(outputs, ""), "built=true"); got != 1 {
		t.Fatalf("template built %d times by %d processes, want once:\n%s", got, processes, strings.Join(outputs, "\n"))
	}
}

func TestChangedMigrationBuildsNewTemplate(t *testing.T) {
	t.Parallel()
	first, builtFirst, err := platformtest.Template(t.Context(), migrationSet(rand.Text()))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { platformtest.DropTemplate(t, first) })
	second, builtSecond, err := platformtest.Template(t.Context(), migrationSet(rand.Text()))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { platformtest.DropTemplate(t, second) })
	if first == second || !builtFirst || !builtSecond {
		t.Fatalf("got %s (built %v) and %s (built %v), want two built templates", first, builtFirst, second, builtSecond)
	}
}

func TestNATSPublishesAndReadsBack(t *testing.T) {
	t.Parallel()
	n := platformtest.NATS(t)
	conn, err := nats.Connect(n.URL())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(conn.Close)
	js, err := jetstream.New(conn)
	if err != nil {
		t.Fatal(err)
	}
	stream, err := js.CreateStream(t.Context(), jetstream.StreamConfig{Name: "T", Subjects: []string{"t.>"}})
	if err != nil {
		t.Fatal(err)
	}
	if _, err := js.Publish(t.Context(), "t.one", []byte("hello")); err != nil {
		t.Fatal(err)
	}
	msg, err := stream.GetMsg(t.Context(), 1)
	if err != nil {
		t.Fatal(err)
	}
	if string(msg.Data) != "hello" {
		t.Fatalf("got %q, want hello", msg.Data)
	}
}
