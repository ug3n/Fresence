package proto_test

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"google.golang.org/protobuf/encoding/protojson"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/reflect/protoregistry"
	"google.golang.org/protobuf/types/dynamicpb"
)

const casesDir = "../../tests/cases"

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

func TestTileWireCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	type held struct{ Drawing, Renewal, Withdrawal json.RawMessage }
	check := func(where, name string, raw json.RawMessage) {
		if raw != nil {
			unmarshalContent(t, files, name, where, raw)
		}
	}
	for _, file := range []string{"order", "renewal", "withdrawal"} {
		var cases []struct {
			Name string
			Held []held
			Want *held
		}
		readJSON(t, filepath.Join(casesDir, "tile-drawings", file+".json"), &cases)
		for _, c := range cases {
			if c.Want != nil {
				c.Held = append(c.Held, *c.Want)
			}
			for _, h := range c.Held {
				check(c.Name, "TileDrawing", h.Drawing)
				check(c.Name, "TileRenewal", h.Renewal)
				check(c.Name, "TileWithdrawal", h.Withdrawal)
			}
		}
	}
	var inputs []struct {
		Name   string
		Inputs []json.RawMessage
		Want   struct{ Value, Failure json.RawMessage }
	}
	readJSON(t, filepath.Join(casesDir, "tile-inputs", "merge.json"), &inputs)
	for _, c := range inputs {
		for _, in := range c.Inputs {
			check(c.Name, "TileInput", in)
		}
		check(c.Name, "InputValue", c.Want.Value)
		check(c.Name, "InputFailure", c.Want.Failure)
	}
	var asked []struct {
		Name     string
		Settings map[string]json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-inputs", "asked.json"), &asked)
	for _, c := range asked {
		for _, value := range c.Settings {
			check(c.Name, "FieldValue", value)
		}
	}
	var records []struct {
		Name          string
		Objects, Want []json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-records", "merge.json"), &records)
	for _, c := range records {
		for _, object := range c.Objects {
			check(c.Name, "TileRecords", object)
		}
		for _, record := range c.Want {
			check(c.Name, "TileRecord", record)
		}
	}
}

func TestTileStateCasesAreContentProtojson(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	check := func(where, name string, raw json.RawMessage) { unmarshalContent(t, files, name, where, raw) }
	var moments []struct {
		Name    string
		Drawing json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-drawings", "moment.json"), &moments)
	for _, c := range moments {
		check(c.Name, "TileDrawing", c.Drawing)
	}
	var snapshots []struct {
		Name string
		Log  []json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-snapshots", "order.json"), &snapshots)
	for _, c := range snapshots {
		for _, snapshot := range c.Log {
			check(c.Name, "TileSnapshot", snapshot)
		}
	}
	var rooms []struct {
		Name    string
		Records []json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-records", "room.json"), &rooms)
	for _, c := range rooms {
		for _, record := range c.Records {
			check(c.Name, "TileRecord", record)
		}
	}
	var facts []struct {
		Name string
		Sets [][]json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-facts", "shown.json"), &facts)
	for _, c := range facts {
		for _, set := range c.Sets {
			for _, value := range set {
				if string(value) != "null" {
					check(c.Name, "FieldValue", value)
				}
			}
		}
	}
	var placed []struct {
		Name   string
		Placed json.RawMessage
		Shown  []json.RawMessage
	}
	readJSON(t, filepath.Join(casesDir, "tile-sharing", "placed.json"), &placed)
	for _, c := range placed {
		for _, tile := range append(c.Shown, c.Placed) {
			check(c.Name, "PlacedTile", tile)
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
