package protocol

import (
	"path/filepath"
	"testing"
)

func TestTileRulesMatchSchemas(t *testing.T) {
	t.Parallel()
	compiler := schemaCompiler(t)
	for _, name := range []string{"rule", "edges"} {
		path := filepath.Join(protocolDir, "tests", "cases", name+".schema.json")
		if err := compiler.AddResource("https://fresence.client/engine/model/cases/"+name+".json", readInstance(t, path)); err != nil {
			t.Fatal(err)
		}
	}
	assertValid := func(id string, paths ...string) {
		schema, err := compiler.Compile(id)
		if err != nil {
			t.Fatal(err)
		}
		for _, path := range paths {
			if err := schema.Validate(readInstance(t, path)); err != nil {
				t.Errorf("%s: %v", path, err)
			}
		}
	}
	rules, _ := filepath.Glob(filepath.Join(protocolDir, "tests", "cases", "rules", "*.json"))
	if len(rules) == 0 {
		t.Fatal("no tile rules in cases/rules")
	}
	assertValid("https://fresence.client/engine/model/cases/rule.json", rules...)
	assertValid("https://fresence.client/engine/model/cases/edges.json", filepath.Join(protocolDir, "tests", "cases", "edges.json"))
}

func TestStickerVectorsMatchSchema(t *testing.T) {
	t.Parallel()
	assertFoldVectors(t, "stickers")
}

func TestAccountVectorsMatchSchema(t *testing.T) {
	t.Parallel()
	assertFoldVectors(t, "account")
}

func TestSceneCasesMatchSchema(t *testing.T) {
	t.Parallel()
	assertFoldVectors(t, "scene")
}

func TestTileWireCasesMatchSchema(t *testing.T) {
	t.Parallel()
	for _, kind := range []string{"tile-drawings", "tile-inputs", "tile-records", "tile-bounds", "tile-snapshots", "tile-facts", "tile-sharing", "tile-canvas"} {
		assertFoldVectors(t, kind)
	}
}

func assertFoldVectors(t *testing.T, kind string) {
	t.Helper()
	compiler := schemaCompiler(t)
	id := "https://fresence.client/engine/model/cases/" + kind + ".json"
	if err := compiler.AddResource(id, readInstance(t, filepath.Join(protocolDir, "tests", "cases", kind+".schema.json"))); err != nil {
		t.Fatal(err)
	}
	schema, err := compiler.Compile(id)
	if err != nil {
		t.Fatal(err)
	}
	vectors, _ := filepath.Glob(filepath.Join(protocolDir, "tests", "cases", kind, "*.json"))
	if len(vectors) == 0 {
		t.Fatal("no vectors in cases/" + kind)
	}
	for _, path := range vectors {
		if err := schema.Validate(readInstance(t, path)); err != nil {
			t.Errorf("%s: %v", path, err)
		}
	}
}
