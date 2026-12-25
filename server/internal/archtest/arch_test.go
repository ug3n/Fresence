package archtest

import (
	"encoding/json"
	"errors"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

const (
	cmdPrefix      = "github.com/ug3n/Fresence/server/cmd/"
	internalPrefix = "github.com/ug3n/Fresence/server/internal/"
	testkitPath    = internalPrefix + "testkit"
)

// Packages that are not contexts; feedback belongs to cmd/fresence-ops.
var shared = []string{"platform", "archtest", "feedback", "testkit"}

type pkg struct {
	ImportPath string   `json:"ImportPath"`
	Imports    []string `json:"Imports"`
}

// contextOf splits ".../server/internal/rooms/internal/application" into "rooms" and "internal/application".
func contextOf(importPath string) (name, rest string, ok bool) {
	tail, ok := strings.CutPrefix(importPath, internalPrefix)
	if !ok {
		return "", "", false
	}
	name, rest, _ = strings.Cut(tail, "/")
	if slices.Contains(shared, name) {
		return "", "", false
	}
	return name, rest, true
}

func violations(pkgs []pkg) []string {
	var out []string
	for _, p := range pkgs {
		from, _, fromContext := contextOf(p.ImportPath)
		fromCmd := strings.HasPrefix(p.ImportPath, cmdPrefix)
		for _, imp := range p.Imports {
			if imp == testkitPath {
				out = append(out, p.ImportPath+" imports "+imp+"; test support is for _test files only")
				continue
			}
			to, rest, ok := contextOf(imp)
			if !ok || to == from {
				continue
			}
			switch {
			case rest == "" && !fromCmd:
				out = append(out, p.ImportPath+" imports the root of context "+to+"; only cmd/ wires contexts")
			case rest != "" && rest != "events" && (fromContext || fromCmd):
				out = append(out, p.ImportPath+" imports "+imp+"; another context is reachable only through "+to+"/events")
			}
		}
	}
	return out
}

func listServer(t *testing.T) []pkg {
	t.Helper()
	cmd := exec.CommandContext(t.Context(), "go", "list", "-json", "github.com/ug3n/Fresence/server/...")
	out, err := cmd.Output()
	if err != nil {
		t.Fatalf("go list: %v", err)
	}
	var pkgs []pkg
	dec := json.NewDecoder(strings.NewReader(string(out)))
	for {
		var p pkg
		if err := dec.Decode(&p); errors.Is(err, io.EOF) {
			return pkgs
		} else if err != nil {
			t.Fatal(err)
		}
		pkgs = append(pkgs, p)
	}
}

func TestServerTreeFollowsContextRules(t *testing.T) {
	t.Parallel()
	if v := violations(listServer(t)); len(v) > 0 {
		t.Fatal(strings.Join(v, "\n"))
	}
}

func TestExemptPackagesExist(t *testing.T) {
	t.Parallel()
	for _, name := range shared {
		if _, err := os.Stat(filepath.Join("..", name)); err != nil {
			t.Errorf("%s is exempt from the context rules but not in server/internal: %v", name, err)
		}
	}
}

func TestViolationsCatchBrokenRules(t *testing.T) {
	t.Parallel()
	const s = internalPrefix
	for _, tc := range []struct {
		name string
		pkg  pkg
		want int
	}{
		{"events import", pkg{s + "delivery/internal/application", []string{s + "rooms/events"}}, 0},
		{"own layers", pkg{s + "rooms/internal/application", []string{s + "rooms/internal/domain"}}, 0},
		{"platform", pkg{s + "rooms/internal/presentation", []string{s + "platform"}}, 0},
		{"cmd wires roots", pkg{cmdPrefix + "fresence-server", []string{s + "rooms"}}, 0},
		{"layer of another context", pkg{s + "delivery/internal/application", []string{s + "rooms/internal/domain"}}, 1},
		{"root of another context", pkg{s + "delivery", []string{s + "rooms"}}, 1},
		{"root from platform", pkg{s + "platform", []string{s + "rooms"}}, 1},
		{"cmd reaching inside", pkg{cmdPrefix + "fresence-server", []string{s + "rooms/internal/application"}}, 1},
		{"production importing testkit", pkg{s + "rooms/internal/application", []string{s + "testkit"}}, 1},
		{"cmd importing testkit", pkg{cmdPrefix + "fresence-server", []string{s + "testkit"}}, 1},
		{"testkit importing a context root", pkg{s + "testkit", []string{s + "rooms"}}, 1},
	} {
		if got := violations([]pkg{tc.pkg}); len(got) != tc.want {
			t.Errorf("%s: got %q, want %d violations", tc.name, got, tc.want)
		}
	}
}
