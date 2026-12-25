package domain

import (
	"strings"
	"testing"
)

func TestEveryNameAClientAsksForIsAValidAsset(t *testing.T) {
	t.Parallel()
	for _, name := range []string{
		"checksums.txt", "checksums.txt.sig", "fresence-third-party-notices.txt", "mpl-sources-v0.22.0.tar.gz",
		"fresence-android.apk", "fresence-windows-amd64-setup.exe",
		"fresence-desktop-linux-amd64.tar.gz", "fresence-desktop-linux-arm64.tar.gz",
		"fresence-v0.5.0.apk", "fresence-linux-amd64", "fresence-linux-arm64",
	} {
		if !ValidAsset("", name) || !ValidAsset("v0.22.0", name) || !ValidAsset("v1.0.0-rc.1", name) {
			t.Errorf("%s is refused", name)
		}
	}
}

func TestOtherNamesAndTagsAreNotAssets(t *testing.T) {
	t.Parallel()
	for _, c := range [][2]string{
		{"", "app.apk"},
		{"", ".env"},
		{"", "fresence-"},
		{"", "fresence-" + strings.Repeat("a", maxAssetBytes)},
		{"main", "checksums.txt"},
		{"v1.2.3-" + strings.Repeat("a", maxTagBytes), "checksums.txt"},
	} {
		if ValidAsset(c[0], c[1]) {
			t.Errorf("tag %q name %q passed", c[0], c[1])
		}
	}
}
