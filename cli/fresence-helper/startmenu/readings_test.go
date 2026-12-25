package startmenu

import (
	"bytes"
	"image"
	"image/png"
	"testing"
)

func knownFolders(id string) (string, bool) {
	folders := map[string]string{
		"{6D809377-6AF0-444B-8957-A3773F02200E}": `C:\Program Files`,
		"{F1B32785-6FBA-4FCF-9D55-7B8E7F157091}": `C:\Users\me\AppData\Local\`,
	}
	path, ok := folders[id]
	return path, ok
}

func TestExeOfAppIDResolvesAKnownFolder(t *testing.T) {
	cases := map[string]string{
		`{6D809377-6AF0-444B-8957-A3773F02200E}\Mozilla Firefox\firefox.exe`: `C:\Program Files\Mozilla Firefox\firefox.exe`,
		`{F1B32785-6FBA-4FCF-9D55-7B8E7F157091}\Discord\Update.EXE`:          `C:\Users\me\AppData\Local\Discord\Update.EXE`,
		`D:\Games\tool.exe`: `D:\Games\tool.exe`,
	}
	for appID, want := range cases {
		if got := exeOfAppID(appID, knownFolders); got != want {
			t.Errorf("exeOfAppID(%q) = %q, want %q", appID, got, want)
		}
	}
}

func TestExeOfAppIDLeavesOtherIDsUnresolved(t *testing.T) {
	ids := []string{
		"Microsoft.WindowsCalculator_8wekyb3d8bbwe!App",
		"Chrome",
		"308046B0AF4A39CB",
		`{00000000-0000-0000-0000-000000000000}\Unknown\app.exe`,
		`{6D809377-6AF0-444B-8957-A3773F02200E}\Manual\readme.txt`,
		`{6D809377-6AF0-444B-8957-A3773F02200E}`,
		"https://example.com/app.exe",
		"",
	}
	for _, appID := range ids {
		if got := exeOfAppID(appID, knownFolders); got != "" {
			t.Errorf("exeOfAppID(%q) = %q, want none", appID, got)
		}
	}
}

func TestIconPNGSwapsChannels(t *testing.T) {
	bgra := []byte{0x10, 0x20, 0x30, 0xff, 0, 0, 0, 0}
	img := decodeIcon(t, bgra, 2, 1)
	if r, g, b, a := img.At(0, 0).RGBA(); r>>8 != 0x30 || g>>8 != 0x20 || b>>8 != 0x10 || a>>8 != 0xff {
		t.Fatalf("pixel = %x %x %x %x, want 30 20 10 ff", r>>8, g>>8, b>>8, a>>8)
	}
	if _, _, _, a := img.At(1, 0).RGBA(); a != 0 {
		t.Fatalf("alpha = %x, want a transparent pixel to stay transparent", a)
	}
}

func TestIconPNGWithoutAlphaIsOpaque(t *testing.T) {
	img := decodeIcon(t, []byte{0x10, 0x20, 0x30, 0, 0x40, 0x50, 0x60, 0}, 2, 1)
	for x := range 2 {
		if _, _, _, a := img.At(x, 0).RGBA(); a>>8 != 0xff {
			t.Fatalf("alpha at %d = %x, want opaque", x, a>>8)
		}
	}
}

func decodeIcon(t *testing.T, bgra []byte, width, height int) image.Image {
	t.Helper()
	data, err := iconPNG(bgra, width, height)
	if err != nil {
		t.Fatalf("iconPNG: %v", err)
	}
	img, err := png.Decode(bytes.NewReader(data))
	if err != nil {
		t.Fatalf("decode: %v", err)
	}
	if b := img.Bounds(); b.Dx() != width || b.Dy() != height {
		t.Fatalf("size = %v, want %dx%d", b, width, height)
	}
	return img
}
