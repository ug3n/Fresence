package archtest

import (
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"
)

var (
	schemaDecl    = regexp.MustCompile(`(?i)CREATE\s+SCHEMA\s+(?:IF\s+NOT\s+EXISTS\s+)?([a-z_][a-z0-9_]*)`)
	qualifiedName = regexp.MustCompile(`(?i)\b([a-z_][a-z0-9_]*)\.[a-z_][a-z0-9_]*`)
	sqlComment    = regexp.MustCompile(`--[^\n]*`)
)

// foreignSchemas lists the schemas of other contexts a query names; context is the owner of the query.
func foreignSchemas(context, query string, schemas []string) []string {
	var out []string
	for _, m := range qualifiedName.FindAllStringSubmatch(sqlComment.ReplaceAllString(query, ""), -1) {
		name := strings.ToLower(m[1])
		if name != context && slices.Contains(schemas, name) && !slices.Contains(out, name) {
			out = append(out, name)
		}
	}
	return out
}

func declaredSchemas(t *testing.T, root string) []string {
	t.Helper()
	files, err := filepath.Glob(filepath.Join(root, "server/migrations/*.sql"))
	if err != nil {
		t.Fatal(err)
	}
	var out []string
	for _, f := range files {
		data, err := os.ReadFile(f)
		if err != nil {
			t.Fatal(err)
		}
		for _, m := range schemaDecl.FindAllStringSubmatch(string(data), -1) {
			out = append(out, strings.ToLower(m[1]))
		}
	}
	return out
}

func TestQueriesNameOnlyOwnSchema(t *testing.T) {
	t.Parallel()
	root := filepath.Join("..", "..", "..")
	schemas := declaredSchemas(t, root)
	if !slices.Contains(schemas, "platform") {
		t.Fatalf("found schemas %v in server/migrations, want at least platform", schemas)
	}
	internal := filepath.Join(root, "server", "internal")
	files, err := filepath.Glob(filepath.Join(internal, "*", "queries", "*.sql"))
	if err != nil {
		t.Fatal(err)
	}
	contextFiles, err := filepath.Glob(filepath.Join(internal, "*", "internal", "infrastructure", "queries", "*.sql"))
	if err != nil {
		t.Fatal(err)
	}
	for _, f := range append(files, contextFiles...) {
		rel, _ := filepath.Rel(internal, f)
		context, _, _ := strings.Cut(filepath.ToSlash(rel), "/")
		data, err := os.ReadFile(f)
		if err != nil {
			t.Fatal(err)
		}
		if foreign := foreignSchemas(context, string(data), schemas); len(foreign) > 0 {
			t.Errorf("%s names schemas %v; a context queries only its own tables", rel, foreign)
		}
	}
}

func TestForeignSchemasCatchOtherContext(t *testing.T) {
	t.Parallel()
	schemas := []string{"platform", "rooms", "account"}
	for _, tc := range []struct {
		name, query string
		want        []string
	}{
		{"own schema", "SELECT r.id FROM rooms.rooms r JOIN rooms.members m ON m.room_id = r.id", nil},
		{"other schema", "SELECT * FROM rooms.rooms JOIN account.devices d ON true", []string{"account"}},
		{"platform outbox", "INSERT INTO platform.outbox (subject) VALUES ($1)", []string{"platform"}},
		{"comment", "-- see account.devices\nSELECT 1 FROM rooms.rooms", nil},
	} {
		if got := foreignSchemas("rooms", tc.query, schemas); !slices.Equal(got, tc.want) {
			t.Errorf("%s: got %v, want %v", tc.name, got, tc.want)
		}
	}
}
