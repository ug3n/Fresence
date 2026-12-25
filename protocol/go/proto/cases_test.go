package proto_test

import (
	"encoding/json"
	"maps"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"

	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/reflect/protoregistry"
	"google.golang.org/protobuf/types/dynamicpb"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const casesDir = "../../tests/cases"

var hidePackID = regexp.MustCompile(`^[a-z][a-z0-9_]*$`)

var ruleTypeKinds = map[string]string{"value": "measure", "photo": "photos"}

func readJSON(t *testing.T, path string, into any) {
	t.Helper()
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := json.Unmarshal(raw, into); err != nil {
		t.Fatalf("%s: %v", path, err)
	}
}

func unmarshalContent(t *testing.T, files *protoregistry.Files, name, where string, raw json.RawMessage) {
	t.Helper()
	msg := dynamicpb.NewMessage(findMessage(t, files, protoreflect.FullName("fresence.content.v1."+name)))
	if err := protojson.Unmarshal(raw, msg); err != nil {
		t.Errorf("%s: %s: %v", where, name, err)
	}
}

func formNames(t *testing.T, files *protoregistry.Files) map[string]bool {
	t.Helper()
	desc, err := files.FindDescriptorByName("fresence.content.v1.Form")
	if err != nil {
		t.Fatal(err)
	}
	enum, ok := desc.(protoreflect.EnumDescriptor)
	if !ok {
		t.Fatal("Form is not an enum")
	}
	values := enum.Values()
	names := map[string]bool{}
	for i := range values.Len() {
		names[string(values.Get(i).Name())] = true
	}
	return names
}

func TestTileCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	forms := formNames(t, files)
	type widgetWant struct {
		Form string `json:"form"`
	}
	type tileCase struct {
		Name   string `json:"name"`
		Device struct {
			Card struct {
				Row    []json.RawMessage `json:"row"`
				Detail []json.RawMessage `json:"detail"`
			} `json:"card"`
			State json.RawMessage `json:"state"`
		} `json:"device"`
		Want map[string][]widgetWant `json:"want"`
	}
	paths, _ := filepath.Glob(filepath.Join(casesDir, "tiles", "*.json"))
	if len(paths) == 0 {
		t.Fatal("no tile cases")
	}
	for _, path := range paths {
		var cases []tileCase
		readJSON(t, path, &cases)
		for _, c := range cases {
			where := path + ": " + c.Name
			for _, w := range slices.Concat(c.Device.Card.Row, c.Device.Card.Detail) {
				unmarshalContent(t, files, "Widget", where, w)
			}
			if c.Device.State != nil {
				unmarshalContent(t, files, "SectionContent", where, c.Device.State)
			}
			for _, side := range c.Want {
				for _, w := range side {
					if w.Form != "" && !forms[w.Form] {
						t.Errorf("%s: want form %q is not a content.v1 Form", where, w.Form)
					}
				}
			}
		}
	}
}

func TestEdgeCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	var edges []struct {
		Name  string          `json:"name"`
		State json.RawMessage `json:"state"`
	}
	readJSON(t, filepath.Join(casesDir, "edges.json"), &edges)
	for _, e := range edges {
		unmarshalContent(t, files, "SectionContent", "edges.json: "+e.Name, e.State)
	}
}

func TestRuleSchemaEnumsAreProtoNames(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	var schema struct {
		Defs map[string]struct {
			Enum []string `json:"enum"`
		} `json:"$defs"`
	}
	readJSON(t, filepath.Join(casesDir, "rule.schema.json"), &schema)
	forms := formNames(t, files)
	for _, f := range schema.Defs["Form"].Enum {
		if !forms["FORM_"+strings.ToUpper(f)] {
			t.Errorf("rule form %q is not a content.v1 Form", f)
		}
	}
	kinds := findMessage(t, files, "fresence.content.v1.Widget").Oneofs().ByName("kind").Fields()
	for _, typ := range schema.Defs["WidgetType"].Enum {
		kind, ok := ruleTypeKinds[typ]
		if !ok {
			kind = typ
		}
		if kinds.ByName(protoreflect.Name(kind)) == nil {
			t.Errorf("rule type %q has no Widget kind %q", typ, kind)
		}
	}
}

func TestHidePacksFitHideSettings(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	hide := dynamicpb.NewMessage(findMessage(t, files, "fresence.content.v1.HideSettings"))
	fields := hide.Descriptor().Fields()
	for _, id := range slices.Sorted(maps.Keys(protocol.HidePacks)) {
		if !hidePackID.MatchString(id) {
			t.Errorf("pack id %q does not match %s", id, hidePackID)
		}
		hide.Mutable(fields.ByName("packs")).List().Append(protoreflect.ValueOfString(id))
		for _, rule := range protocol.HidePacks[id] {
			if rule == "" {
				t.Errorf("pack %s has an empty rule", id)
			}
			hide.Mutable(fields.ByName("rules")).List().Append(protoreflect.ValueOfString(rule))
		}
	}
	raw, err := protojson.Marshal(hide)
	if err != nil {
		t.Fatal(err)
	}
	back := dynamicpb.NewMessage(hide.Descriptor())
	if err := protojson.Unmarshal(raw, back); err != nil {
		t.Fatal(err)
	}
	if back.Get(fields.ByName("packs")).List().Len() != len(protocol.HidePacks) {
		t.Fatal("packs lost in a round trip")
	}
}
