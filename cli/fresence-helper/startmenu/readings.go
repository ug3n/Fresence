package startmenu

import (
	"bytes"
	"image"
	"image/png"
	"strings"
)

// A Win32 entry of the Start menu without its own AppUserModelID is named by its
// exe, either as "{KNOWNFOLDERID}\relative\path.exe" or as an absolute path.
func exeOfAppID(appID string, knownFolder func(id string) (string, bool)) string {
	path := appID
	if strings.HasPrefix(appID, "{") {
		id, rest, ok := strings.Cut(appID, `}\`)
		if !ok {
			return ""
		}
		folder, ok := knownFolder(id + "}")
		if !ok {
			return ""
		}
		path = strings.TrimRight(folder, `\`) + `\` + rest
	} else if len(appID) < 3 || appID[1] != ':' || appID[2] != '\\' {
		return ""
	}
	if !strings.HasSuffix(strings.ToLower(path), ".exe") {
		return ""
	}
	return path
}

// The shell hands out icons as top-down 32-bit BGRA with premultiplied alpha,
// and an icon without an alpha channel leaves it zero everywhere.
func iconPNG(bgra []byte, width, height int) ([]byte, error) {
	img := image.NewRGBA(image.Rect(0, 0, width, height))
	opaque := !hasAlpha(bgra)
	for i := 0; i+3 < len(bgra) && i+3 < len(img.Pix); i += 4 {
		img.Pix[i], img.Pix[i+1], img.Pix[i+2], img.Pix[i+3] = bgra[i+2], bgra[i+1], bgra[i], bgra[i+3]
		if opaque {
			img.Pix[i+3] = 0xff
		}
	}
	var out bytes.Buffer
	if err := png.Encode(&out, img); err != nil {
		return nil, err
	}
	return out.Bytes(), nil
}

func hasAlpha(bgra []byte) bool {
	for i := 3; i < len(bgra); i += 4 {
		if bgra[i] != 0 {
			return true
		}
	}
	return false
}
