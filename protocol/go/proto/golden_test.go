package proto_test

import (
	"encoding/hex"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"google.golang.org/protobuf/encoding/prototext"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/types/dynamicpb"
)

const (
	goldenDir     = "../../tests/testdata/golden/content"
	messageHeader = "# proto-message: "
)

// TestContentGoldenBytes pins the wire bytes of content.v1: each .textproto must encode to the bytes of its .hex.
// The Kotlin test ContentGoldenTest decodes the same hex files. GOLDEN_UPDATE=1 rewrites the hex files.
func TestContentGoldenBytes(t *testing.T) {
	t.Parallel()
	files, err := filepath.Glob(filepath.Join(goldenDir, "*.textproto"))
	if err != nil || len(files) == 0 {
		t.Fatalf("no golden textproto in %s: %v", goldenDir, err)
	}
	registry := buildFiles(t, buildImage(t))
	for _, path := range files {
		t.Run(strings.TrimSuffix(filepath.Base(path), ".textproto"), func(t *testing.T) {
			t.Parallel()
			text, err := os.ReadFile(path)
			if err != nil {
				t.Fatal(err)
			}
			header, _, _ := strings.Cut(string(text), "\n")
			name, ok := strings.CutPrefix(header, messageHeader)
			if !ok {
				t.Fatalf("first line must be %q<full name>", messageHeader)
			}
			message := dynamicpb.NewMessage(findMessage(t, registry, protoreflect.FullName(name)))
			if err := prototext.Unmarshal(text, message); err != nil {
				t.Fatal(err)
			}
			wire, err := proto.MarshalOptions{Deterministic: true}.Marshal(message)
			if err != nil {
				t.Fatal(err)
			}
			want := hex.EncodeToString(wire) + "\n"
			hexPath := strings.TrimSuffix(path, ".textproto") + ".hex"
			if os.Getenv("GOLDEN_UPDATE") == "1" {
				if err := os.WriteFile(hexPath, []byte(want), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			got, err := os.ReadFile(hexPath)
			if err != nil {
				t.Fatal(err)
			}
			if string(got) != want {
				t.Fatalf("%s\n got %swant %s", hexPath, got, want)
			}
		})
	}
}
