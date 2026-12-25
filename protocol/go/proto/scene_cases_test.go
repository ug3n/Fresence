package proto_test

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"unicode/utf16"

	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/types/dynamicpb"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

type sceneCase struct {
	Name   string          `json:"name"`
	Scene  json.RawMessage `json:"scene,omitempty"`
	Wire   string          `json:"wire"`
	Pad    *scenePad       `json:"pad,omitempty"`
	Expect json.RawMessage `json:"expect"`
}

type scenePad struct {
	Count int             `json:"count"`
	Node  json.RawMessage `json:"node"`
	Wire  string          `json:"wire"`
}

type sceneMeasure struct {
	nodes, loopKeys, goo, gooBlobs, text, path, tap int
	width, height                                   float64
}

// The Kotlin test SceneCasesTest reads the same bytes.
func TestSceneCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	paths, err := filepath.Glob(filepath.Join(casesDir, "scene", "*.json"))
	if err != nil || len(paths) == 0 {
		t.Fatalf("no cases in %s/scene: %v", casesDir, err)
	}
	files := buildFiles(t, buildImage(t))
	scene := findMessage(t, files, "fresence.content.v1.Scene")
	update := os.Getenv("GOLDEN_UPDATE") == "1"
	encode := func(t *testing.T, raw json.RawMessage) string {
		t.Helper()
		msg := dynamicpb.NewMessage(scene)
		if err := protojson.Unmarshal(raw, msg); err != nil {
			t.Fatal(err)
		}
		wire, err := proto.MarshalOptions{Deterministic: true}.Marshal(msg)
		if err != nil {
			t.Fatal(err)
		}
		return base64.StdEncoding.EncodeToString(wire)
	}
	for _, path := range paths {
		t.Run(filepath.Base(path), func(t *testing.T) {
			t.Parallel()
			var c sceneCase
			readJSON(t, path, &c)
			pin := func(wire *string, of json.RawMessage) {
				want := encode(t, of)
				if update {
					*wire = want
				}
				if *wire != want {
					t.Errorf("wire does not encode %s, want %s", of, want)
				}
			}
			if c.Scene != nil {
				pin(&c.Wire, c.Scene)
			}
			if c.Pad != nil {
				pin(&c.Pad.Wire, json.RawMessage(`{"nodes":[`+string(c.Pad.Node)+`]}`))
			}
			if update {
				writeCase(t, path, c)
			}
			assertBreaks(t, scene, c)
		})
	}
}

func writeCase(t *testing.T, path string, c any) {
	t.Helper()
	var out bytes.Buffer
	enc := json.NewEncoder(&out)
	enc.SetEscapeHTML(false)
	enc.SetIndent("", "  ")
	if err := enc.Encode(c); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, out.Bytes(), 0o600); err != nil {
		t.Fatal(err)
	}
}

func assertBreaks(t *testing.T, desc protoreflect.MessageDescriptor, c sceneCase) {
	t.Helper()
	decode := func(s string) []byte {
		raw, err := base64.StdEncoding.DecodeString(s)
		if err != nil {
			t.Fatal(err)
		}
		return raw
	}
	wire := decode(c.Wire)
	if c.Pad != nil {
		wire = append(wire, bytes.Repeat(decode(c.Pad.Wire), c.Pad.Count)...)
	}
	msg := dynamicpb.NewMessage(desc)
	if err := proto.Unmarshal(wire, msg); err != nil {
		t.Fatal(err)
	}
	var m sceneMeasure
	m.walk(msg)
	num := func(name protoreflect.Name) float64 { return msg.Get(desc.Fields().ByName(name)).Float() }
	m.width, m.height = num("width"), num("height")

	maxWidth := float64(protocol.CardGridCols*72 + (protocol.CardGridCols-1)*8)
	maxHeight := float64(protocol.CardDetailGridRows*72 + (protocol.CardDetailGridRows-1)*8)
	broken := map[string]bool{
		"version":  msg.Get(desc.Fields().ByName("version")).Uint() > protocol.SceneVersion,
		"bytes":    len(wire) > protocol.SceneMaxBytes,
		"nodes":    m.nodes > protocol.SceneMaxNodes,
		"loopKeys": m.loopKeys > protocol.SceneMaxLoopKeys,
		"goo":      m.goo > protocol.SceneMaxGoo,
		"gooBlobs": m.gooBlobs > protocol.SceneMaxGooBlobs,
		"text":     m.text > protocol.SceneMaxTextChars,
		"path":     m.path > protocol.SceneMaxPathBytes,
		"tap":      m.tap > protocol.SceneMaxTapValueBytes,
		"size":     m.width > maxWidth || m.height > maxHeight,
	}
	var expect struct {
		Breaks string `json:"breaks"`
	}
	if err := json.Unmarshal(c.Expect, &expect); err != nil {
		t.Fatal(err)
	}
	for bound, is := range broken {
		if is != (bound == expect.Breaks) {
			t.Errorf("bound %q broken = %v, the case names %q", bound, is, expect.Breaks)
		}
	}
}

func (m *sceneMeasure) walk(msg protoreflect.Message) {
	switch msg.Descriptor().Name() {
	case "SceneNode":
		m.nodes++
	case "Loop":
		m.loopKeys += msg.Get(msg.Descriptor().Fields().ByName("keys")).List().Len()
	case "SceneText":
		m.text += len(utf16.Encode([]rune(msg.Get(msg.Descriptor().Fields().ByName("text")).String())))
	case "SceneGoo":
		m.goo++
		m.gooBlobs = max(m.gooBlobs, msg.Get(msg.Descriptor().Fields().ByName("blobs")).List().Len()/3)
	case "Tap":
		m.tap = max(m.tap, len(msg.Get(msg.Descriptor().Fields().ByName("text")).String()))
	case "ScenePath":
		m.path = max(m.path, len(msg.Get(msg.Descriptor().Fields().ByName("d")).String()))
	case "SceneShape":
		m.path = max(m.path, len(msg.Get(msg.Descriptor().Fields().ByName("shape")).String()))
	}
	msg.Range(func(field protoreflect.FieldDescriptor, v protoreflect.Value) bool {
		switch {
		case field.Kind() != protoreflect.MessageKind:
		case field.IsList():
			for i := range v.List().Len() {
				m.walk(v.List().Get(i).Message())
			}
		default:
			m.walk(v.Message())
		}
		return true
	})
}
