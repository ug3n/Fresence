package protocol

import (
	"bytes"
	"encoding/json"
	"maps"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"regexp"
	"slices"
	"strings"
	"testing"

	"github.com/santhosh-tekuri/jsonschema/v6"
)

const protocolDir = ".."

var typesByDef = map[string]map[string]func() any{
	"feedback": {
		"FeedbackReport": func() any { return new(FeedbackReport) },
	},
	"helper": {
		"HelperRequest": func() any { return new(HelperRequest) },
		"HelperReply":   func() any { return new(HelperReply) },
		"HelperEvent":   func() any { return new(HelperEvent) },
		"LocalError":    func() any { return new(LocalError) },
	},
	"local_api": {
		"ApiRequest": func() any { return new(ApiRequest) },
		"ApiReply":   func() any { return new(ApiReply) },
	},
}

func TestExamplesMatchSchemas(t *testing.T) {
	t.Parallel()
	compiler := schemaCompiler(t)
	for file, defs := range typesByDef {
		for def, newType := range defs {
			assertExamples(t, compiler, filepath.Join(file, def), schemaID(file)+"#/$defs/"+def, newType)
		}
	}
}

func assertExamples(t *testing.T, compiler *jsonschema.Compiler, dir, id string, newType func() any) {
	t.Helper()
	schema, err := compiler.Compile(id)
	if err != nil {
		t.Fatalf("compile %s: %v", id, err)
	}
	for _, path := range examples(t, dir) {
		t.Run(dir+"/"+filepath.Base(path), func(t *testing.T) {
			if err := schema.Validate(readInstance(t, path)); err != nil {
				t.Fatal(err)
			}
			if !hasNull(readInstance(t, path)) {
				assertRoundTrip(t, path, newType())
			}
		})
	}
	invalid, _ := filepath.Glob(filepath.Join(protocolDir, "json", "examples", dir, "invalid", "*.json"))
	for _, path := range invalid {
		t.Run(dir+"/invalid/"+filepath.Base(path), func(t *testing.T) {
			if schema.Validate(readInstance(t, path)) == nil {
				t.Fatal("accepted")
			}
		})
	}
}

func TestTypesMatchSchemas(t *testing.T) {
	t.Parallel()
	args := generateArgs(t)
	out := filepath.Join(t.TempDir(), "types.go")
	for i, arg := range args {
		if arg == "--output" {
			args[i+1] = out
		}
	}
	cmd := exec.CommandContext(t.Context(), "go", args...)
	if output, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("%v: %s", err, output)
	}
	want, _ := os.ReadFile(out)
	got, _ := os.ReadFile("types.go")
	if !bytes.Equal(got, want) {
		t.Fatal("types.go is stale, run go generate")
	}
}

func schemaCompiler(t *testing.T) *jsonschema.Compiler {
	t.Helper()
	compiler := jsonschema.NewCompiler()
	compiler.AssertFormat()
	paths, _ := filepath.Glob(filepath.Join(protocolDir, "json", "schema", "*.json"))
	for _, path := range paths {
		name := strings.TrimSuffix(filepath.Base(path), ".json")
		if err := compiler.AddResource(schemaID(name), readInstance(t, path)); err != nil {
			t.Fatal(err)
		}
	}
	return compiler
}

func schemaID(name string) string {
	return "https://fresence.client/engine/model/" + name + ".json"
}

func examples(t *testing.T, dir string) []string {
	t.Helper()
	paths, err := filepath.Glob(filepath.Join(protocolDir, "json", "examples", dir, "*.json"))
	if err != nil || len(paths) == 0 {
		t.Fatalf("no examples in %s", dir)
	}
	return paths
}

func readInstance(t *testing.T, path string) any {
	t.Helper()
	f, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	doc, err := jsonschema.UnmarshalJSON(f)
	if err != nil {
		t.Fatalf("%s: %v", path, err)
	}
	return doc
}

func assertRoundTrip(t *testing.T, path string, typed any) {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(data, typed); err != nil {
		t.Fatal(err)
	}
	encoded, err := json.Marshal(typed)
	if err != nil {
		t.Fatal(err)
	}
	var want, got any
	json.Unmarshal(data, &want)
	json.Unmarshal(encoded, &got)
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("round trip lost data:\nwant %v\ngot  %v", want, got)
	}
}

func hasNull(v any) bool {
	switch v := v.(type) {
	case nil:
		return true
	case map[string]any:
		return slices.ContainsFunc(slices.Collect(maps.Values(v)), hasNull)
	case []any:
		return slices.ContainsFunc(v, hasNull)
	}
	return false
}

var generateDirective = regexp.MustCompile(`(?m)^//go:generate go (.+)$`)

func generateArgs(t *testing.T) []string {
	t.Helper()
	src, err := os.ReadFile("protocol.go")
	if err != nil {
		t.Fatal(err)
	}
	m := generateDirective.FindSubmatch(src)
	if m == nil {
		t.Fatal("no go:generate directive in protocol.go")
	}
	return strings.Fields(string(m[1]))
}
