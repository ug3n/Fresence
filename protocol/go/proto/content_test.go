package proto_test

import (
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"google.golang.org/protobuf/encoding/prototext"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protodesc"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/reflect/protoregistry"
	"google.golang.org/protobuf/types/descriptorpb"
	"google.golang.org/protobuf/types/dynamicpb"
)

const (
	contentPackage = "fresence.content.v1"
	localDir       = "fresence/local/"
	localConfig    = "fresence/local/v1/config.proto"
	bodyOneof      = "body"
)

var bodiesWithoutRegistryEntry = []string{"value", "photo", "clip", "refreshed", "scene", "accessory"}

// touchSources reads every file under the module so that go test caches by their content, not by the buf binary.
func touchSources(t *testing.T) {
	t.Helper()
	err := filepath.WalkDir("../../protobuf/proto", func(path string, entry os.DirEntry, err error) error {
		if err != nil || entry.IsDir() {
			return err
		}
		_, err = os.ReadFile(path)
		return err
	})
	if err != nil {
		t.Fatal(err)
	}
}

func buildImage(t *testing.T) *descriptorpb.FileDescriptorSet {
	t.Helper()
	touchSources(t)
	image := filepath.Join(t.TempDir(), "image.binpb")
	cmd := exec.CommandContext(t.Context(), "go", "tool", "buf", "build", "-o", image)
	cmd.Dir = "../../protobuf"
	if out, err := cmd.CombinedOutput(); err != nil {
		t.Fatalf("buf build: %v\n%s", err, out)
	}
	raw, err := os.ReadFile(image)
	if err != nil {
		t.Fatal(err)
	}
	set := &descriptorpb.FileDescriptorSet{}
	if err := proto.Unmarshal(raw, set); err != nil {
		t.Fatal(err)
	}
	return set
}

func buildFiles(t *testing.T, set *descriptorpb.FileDescriptorSet) *protoregistry.Files {
	t.Helper()
	files, err := protodesc.NewFiles(set)
	if err != nil {
		t.Fatal(err)
	}
	return files
}

func localImporters(set *descriptorpb.FileDescriptorSet) []string {
	var importers []string
	for _, file := range set.GetFile() {
		if strings.HasPrefix(file.GetName(), localDir) {
			continue
		}
		if slices.Contains(file.GetDependency(), localConfig) {
			importers = append(importers, file.GetName())
		}
	}
	return importers
}

func TestNoWirePackageImportsLocalConfig(t *testing.T) {
	t.Parallel()
	if importers := localImporters(buildImage(t)); len(importers) > 0 {
		t.Fatalf("files outside fresence/local import fresence.local.v1: %v", importers)
	}
}

func TestLocalImportIsDetected(t *testing.T) {
	t.Parallel()
	set := &descriptorpb.FileDescriptorSet{File: []*descriptorpb.FileDescriptorProto{
		{Name: new(localConfig), Package: new("fresence.local.v1")},
		{Name: new("fresence/local/v1/other.proto"), Dependency: []string{localConfig}},
		{Name: new("fresence/content/v1/bad.proto"), Dependency: []string{localConfig}},
	}}
	got := localImporters(set)
	if !slices.Equal(got, []string{"fresence/content/v1/bad.proto"}) {
		t.Fatalf("importers = %v, want only fresence/content/v1/bad.proto", got)
	}
}

func TestContentPackageHasNoCommandField(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	files.RangeFiles(func(file protoreflect.FileDescriptor) bool {
		if file.Package() != contentPackage {
			return true
		}
		messages := file.Messages()
		for i := range messages.Len() {
			message := messages.Get(i)
			if strings.Contains(strings.ToLower(string(message.Name())), "command") {
				t.Errorf("message %s names a command", message.FullName())
			}
			fields := message.Fields()
			for j := range fields.Len() {
				if strings.Contains(strings.ToLower(string(fields.Get(j).Name())), "command") {
					t.Errorf("field %s names a command", fields.Get(j).FullName())
				}
			}
		}
		return true
	})
}

func findMessage(t *testing.T, files *protoregistry.Files, name protoreflect.FullName) protoreflect.MessageDescriptor {
	t.Helper()
	desc, err := files.FindDescriptorByName(name)
	if err != nil {
		t.Fatal(err)
	}
	message, ok := desc.(protoreflect.MessageDescriptor)
	if !ok {
		t.Fatalf("%s is not a message", name)
	}
	return message
}

func loadRegistry(t *testing.T, files *protoregistry.Files) *dynamicpb.Message {
	t.Helper()
	raw, err := os.ReadFile("../../protobuf/proto/fresence/content/v1/elements.textproto")
	if err != nil {
		t.Fatal(err)
	}
	registry := dynamicpb.NewMessage(findMessage(t, files, "fresence.content.v1.ElementRegistry"))
	if err := prototext.Unmarshal(raw, registry); err != nil {
		t.Fatal(err)
	}
	return registry
}

func TestElementRegistry(t *testing.T) {
	t.Parallel()
	files := buildFiles(t, buildImage(t))
	registry := loadRegistry(t, files)

	element := findMessage(t, files, "fresence.content.v1.Element")
	oneof := element.Oneofs().ByName(bodyOneof)
	if oneof == nil {
		t.Fatal("Element has no oneof body")
	}
	cases := map[string]bool{}
	for i := range oneof.Fields().Len() {
		cases[string(oneof.Fields().Get(i).Name())] = false
	}

	entries := registry.Get(registry.Descriptor().Fields().ByName("elements")).List()
	ids := map[string]bool{}
	for i := range entries.Len() {
		entry := entries.Get(i).Message()
		fields := entry.Descriptor().Fields()
		id := entry.Get(fields.ByName("id")).String()
		body := entry.Get(fields.ByName("body")).String()
		validFor := entry.Get(fields.ByName("valid_for")).Message()
		seconds := validFor.Get(validFor.Descriptor().Fields().ByName("seconds")).Int()

		if id == "" || ids[id] {
			t.Errorf("registry id %q is empty or repeated", id)
		}
		ids[id] = true
		if _, ok := cases[body]; !ok {
			t.Errorf("registry entry %q names body %q, which is not an Element.body case", id, body)
		}
		cases[body] = true
		if slices.Contains(bodiesWithoutRegistryEntry, body) {
			t.Errorf("registry entry %q uses body %q, which has no built-in id", id, body)
		}
		if seconds <= 0 {
			t.Errorf("registry entry %q has valid_for %ds, want positive", id, seconds)
		}
	}
	for body, covered := range cases {
		if !covered && !slices.Contains(bodiesWithoutRegistryEntry, body) {
			t.Errorf("Element.body case %q has no registry entry", body)
		}
	}
}
