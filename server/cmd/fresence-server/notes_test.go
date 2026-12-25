package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// The private notes checkout is optional: <main checkout>-notes, absent in a public clone.
func notesDir(t *testing.T, path string) string {
	t.Helper()
	common, err := exec.CommandContext(t.Context(), "git", "rev-parse", "--path-format=absolute", "--git-common-dir").Output()
	if err != nil {
		t.Skipf("no git checkout: %v", err)
	}
	dir := filepath.Join(filepath.Dir(strings.TrimSpace(string(common)))+"-notes", path)
	if info, err := os.Stat(dir); err != nil || !info.IsDir() {
		t.Skipf("no private notes checkout with %s", path)
	}
	return dir
}
