package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// Checks that need more than this repository read <main checkout>-notes/checks and are skipped without it.
func notesDir(t *testing.T, path string) string {
	t.Helper()
	common, err := exec.CommandContext(t.Context(), "git", "rev-parse", "--path-format=absolute", "--git-common-dir").Output()
	if err != nil {
		t.Skipf("no git checkout: %v", err)
	}
	dir := filepath.Join(filepath.Dir(strings.TrimSpace(string(common)))+"-notes", "checks", path)
	if info, err := os.Stat(dir); err != nil || !info.IsDir() {
		t.Skipf("no checks/%s beside this checkout", path)
	}
	return dir
}
