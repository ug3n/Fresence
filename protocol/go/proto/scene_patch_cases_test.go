package proto_test

import (
	"encoding/base64"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/dynamicpb"
)

type scenePatchCase struct {
	Full  json.RawMessage `json:"full"`
	Patch json.RawMessage `json:"patch"`
	Wire  struct {
		Full  string `json:"full"`
		Patch string `json:"patch"`
	} `json:"wire"`
	Expect json.RawMessage `json:"expect"`
}

// The Kotlin test ScenePatchTest applies the same bytes.
func TestScenePatchCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	paths, err := filepath.Glob(filepath.Join(casesDir, "scene-patch", "*.json"))
	if err != nil || len(paths) == 0 {
		t.Fatalf("no cases in %s/scene-patch: %v", casesDir, err)
	}
	files := buildFiles(t, buildImage(t))
	drawing := findMessage(t, files, "fresence.content.v1.SceneDrawing")
	patch := findMessage(t, files, "fresence.content.v1.ScenePatch")
	for _, path := range paths {
		t.Run(filepath.Base(path), func(t *testing.T) {
			t.Parallel()
			var c scenePatchCase
			readJSON(t, path, &c)
			update := os.Getenv("GOLDEN_UPDATE") == "1"
			pin := func(msg *dynamicpb.Message, raw json.RawMessage, wire *string) {
				t.Helper()
				if err := protojson.Unmarshal(raw, msg); err != nil {
					t.Fatal(err)
				}
				encoded, err := proto.MarshalOptions{Deterministic: true}.Marshal(msg)
				if err != nil {
					t.Fatal(err)
				}
				want := base64.StdEncoding.EncodeToString(encoded)
				if update {
					*wire = want
				}
				if *wire != want {
					t.Errorf("wire does not encode %s, want %s", raw, want)
				}
			}
			pin(dynamicpb.NewMessage(drawing), c.Full, &c.Wire.Full)
			pin(dynamicpb.NewMessage(patch), c.Patch, &c.Wire.Patch)
			if update {
				writeCase(t, path, c)
			}
		})
	}
}
