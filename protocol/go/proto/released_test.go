package proto_test

import (
	"encoding/hex"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"google.golang.org/protobuf/encoding/prototext"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/types/descriptorpb"
	"google.golang.org/protobuf/types/dynamicpb"
)

// content.proto with its imports as tagged v0.30.0: `buf build --path <content.proto> --exclude-source-info` over
// `git archive v0.30.0 protocol/protobuf`.
const releasedImage = "../../tests/testdata/released/content-v0.30.0.binpb"

const (
	contentName = protoreflect.FullName("fresence.content.v1.Content")
	question    = "What is outside the window?"
)

func releasedContent(t *testing.T) protoreflect.MessageDescriptor {
	t.Helper()
	raw, err := os.ReadFile(releasedImage)
	if err != nil {
		t.Fatal(err)
	}
	set := &descriptorpb.FileDescriptorSet{}
	if err := proto.Unmarshal(raw, set); err != nil {
		t.Fatal(err)
	}
	return findMessage(t, buildFiles(t, set), contentName)
}

func goldenContent(t *testing.T, as protoreflect.MessageDescriptor, name string) *dynamicpb.Message {
	t.Helper()
	text, err := os.ReadFile(filepath.Join(goldenDir, name+".hex"))
	if err != nil {
		t.Fatal(err)
	}
	wire, err := hex.DecodeString(strings.TrimSpace(string(text)))
	if err != nil {
		t.Fatal(err)
	}
	message := dynamicpb.NewMessage(as)
	if err := proto.Unmarshal(wire, message); err != nil {
		t.Fatal(err)
	}
	return message
}

func readAs(t *testing.T, as protoreflect.MessageDescriptor, written proto.Message) *dynamicpb.Message {
	t.Helper()
	wire, err := proto.Marshal(written)
	if err != nil {
		t.Fatal(err)
	}
	message := dynamicpb.NewMessage(as)
	if err := proto.Unmarshal(wire, message); err != nil {
		t.Fatal(err)
	}
	return message
}

func fieldOf(message protoreflect.Message, name protoreflect.Name) protoreflect.FieldDescriptor {
	return message.Descriptor().Fields().ByName(name)
}

func stickerTexts(note protoreflect.Message) []string {
	sticker := note.Get(fieldOf(note, "sticker")).Message()
	items := sticker.Get(fieldOf(sticker, "items")).List()
	texts := make([]string, items.Len())
	for i := range texts {
		item := items.Get(i).Message()
		text := item.Get(fieldOf(item, "text")).Message()
		texts[i] = text.Get(fieldOf(text, "text")).String()
	}
	return texts
}

func TestReleasedAppShowsAnExchangeRepeatsItAndSticksItBackPlain(t *testing.T) {
	t.Parallel()
	current := findMessage(t, buildFiles(t, buildImage(t)), contentName)
	released := releasedContent(t)

	sent := goldenContent(t, current, "exchange")
	asked := dynamicpb.NewMessage(current)
	if err := prototext.Unmarshal([]byte(`note { sticker {
		id: "0123456789abcdef"
		paper: PAPER_YELLOW
		items { ink: INK_BLACK text { text: "`+question+`" x: 100 y: 400 size: 150 } }
	} }`), asked); err != nil {
		t.Fatal(err)
	}
	proto.Merge(sent, asked)

	held := readAs(t, released, sent)
	note := held.Get(fieldOf(held, "note")).Message()
	sticker := note.Get(fieldOf(note, "sticker")).Message()
	if got := stickerTexts(note); !slices.Equal(got, []string{question}) {
		t.Fatalf("the released app shows %q, want the question", got)
	}

	held.Set(fieldOf(held, "repeats_seq"), protoreflect.ValueOfInt64(7))
	want := dynamicpb.NewMessage(current)
	proto.Merge(want, sent)
	want.Set(fieldOf(want, "repeats_seq"), protoreflect.ValueOfInt64(7))
	if repeated := readAs(t, current, held); !proto.Equal(want, repeated) {
		t.Fatalf("a repeat by the released app changed the note:\nsent     %v\nrepeated %v", want, repeated)
	}

	back := dynamicpb.NewMessage(released)
	stuck := back.Mutable(fieldOf(back, "note")).Message()
	stuck.Set(fieldOf(stuck, "target"), protoreflect.ValueOfBytes([]byte("fedcba9876543210")))
	stuck.Set(fieldOf(stuck, "target_since_epoch"), protoreflect.ValueOfUint64(1))
	stuck.Set(fieldOf(stuck, "sticker"), protoreflect.ValueOfMessage(sticker))

	returned := readAs(t, current, back)
	plain := returned.Get(fieldOf(returned, "note")).Message()
	if ask := plain.WhichOneof(plain.Descriptor().Oneofs().ByName("ask")); ask != nil {
		t.Errorf("a stick back carries the ask %s", ask.Name())
	}
	if plain.Has(fieldOf(plain, "ends_at")) {
		t.Error("a stick back carries ends_at")
	}
	if got := stickerTexts(plain); !slices.Equal(got, []string{question}) {
		t.Errorf("a stick back shows %q, want the question", got)
	}
}

func TestReleasedAppSeesNoBodyInAnAnswer(t *testing.T) {
	t.Parallel()
	held := goldenContent(t, releasedContent(t), "answer")
	if body := held.WhichOneof(held.Descriptor().Oneofs().ByName("body")); body != nil {
		t.Fatalf("the released app reads an answer as %s", body.Name())
	}
}

func fieldsSet(message protoreflect.Message) []string {
	var names []string
	message.Range(func(field protoreflect.FieldDescriptor, _ protoreflect.Value) bool {
		names = append(names, string(field.Name()))
		return true
	})
	slices.Sort(names)
	return names
}

func detailWidgets(content protoreflect.Message) []protoreflect.Message {
	card := content.Get(fieldOf(content, "card")).Message()
	layout := card.Get(fieldOf(card, "layout")).Message()
	list := layout.Get(fieldOf(layout, "detail")).List()
	widgets := make([]protoreflect.Message, list.Len())
	for i := range widgets {
		widgets[i] = list.Get(i).Message()
	}
	return widgets
}

// The program widget is what ProgramWidgetScenarioTest sees a friend receive.
func TestReleasedAppKeepsOnlyTheNameOfAProgramWidgetAndReadsBuiltInOnesWhole(t *testing.T) {
	t.Parallel()
	current := findMessage(t, buildFiles(t, buildImage(t)), contentName)
	sent := dynamicpb.NewMessage(current)
	if err := prototext.Unmarshal([]byte(`card { layout {
		detail {
			place { cols: 2 rows: 1 }
			label: "Water"
			program { tile: "water" }
			fallback { icon: "widgets" label: "Water" }
		}
		detail {
			place { row: 1 cols: 2 rows: 1 }
			forms: FORM_RING
			battery { devices: "0123456789abcdef" }
			fallback { icon: "battery_full" label: "Battery" }
		}
		detail {
			place { row: 2 cols: 2 rows: 1 }
			forms: FORM_DIAL
			clock {}
			fallback { icon: "schedule" label: "Clock" }
		}
	} }`), sent); err != nil {
		t.Fatal(err)
	}

	read := detailWidgets(readAs(t, releasedContent(t), sent))
	if len(read) != 3 {
		t.Fatalf("the released app reads %d widgets, want 3", len(read))
	}

	program := read[0]
	if got, want := fieldsSet(program), []string{"fallback", "label", "place"}; !slices.Equal(got, want) {
		t.Errorf("the released app reads a program widget as %v, want %v", got, want)
	}
	fallback := program.Get(fieldOf(program, "fallback")).Message()
	if got := fallback.Get(fieldOf(fallback, "label")).String(); got != "Water" {
		t.Errorf("the released app names the placeholder %q, want the tile's name", got)
	}

	written := detailWidgets(sent)
	for i, widget := range read[1:] {
		if unknown := widget.GetUnknown(); len(unknown) != 0 {
			t.Errorf("the released app does not know %x of built-in widget %d", unknown, i+1)
		}
		if got, want := fieldsSet(widget), fieldsSet(written[i+1]); !slices.Equal(got, want) {
			t.Errorf("the released app reads built-in widget %d as %v, want %v", i+1, got, want)
		}
	}
}
