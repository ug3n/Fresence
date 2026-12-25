package main

import (
	"io/fs"
	"os"
	"regexp"
	"slices"
	"strings"
	"testing"

	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

var (
	metricName = regexp.MustCompile(`fresence_[a-z0-9_]+`)
	descName   = regexp.MustCompile(`fqName: "([^"]+)"`)
)

func registeredMetrics(t *testing.T) []string {
	t.Helper()
	deps := platformtest.NewDeps(t)
	// The span drop counter exists only with an exporter.
	deps.Spans = platformtest.NewSpans()
	s3, _ := platformtest.S3(t)
	deps.Tune = func(cfg *platform.Config) {
		cfg.S3, cfg.MediaURLSecret = s3, "0123456789abcdef"
	}
	var registry *prometheus.Registry
	withoutPlatform := modules[1:]
	if _, err := platformtest.Start(t, deps, append(slices.Clone(withoutPlatform), fx.Populate(&registry))...); err != nil {
		t.Fatal(err)
	}
	descs := make(chan *prometheus.Desc)
	go func() {
		registry.Describe(descs)
		close(descs)
	}()
	var names []string
	for d := range descs {
		if m := descName.FindStringSubmatch(d.String()); m != nil {
			names = append(names, m[1])
		}
	}
	return names
}

func isRegistered(queried string, registered []string) bool {
	if slices.Contains(registered, queried) {
		return true
	}
	for _, suffix := range []string{"_bucket", "_count", "_sum"} {
		if base, found := strings.CutSuffix(queried, suffix); found && slices.Contains(registered, base) {
			return true
		}
	}
	return false
}

func TestEveryMetricGrafanaQueriesIsRegistered(t *testing.T) {
	t.Parallel()
	registered := registeredMetrics(t)
	files := os.DirFS(notesDir(t, "dev/admin/grafana"))
	queried := 0
	err := fs.WalkDir(files, ".", func(path string, entry fs.DirEntry, err error) error {
		if err != nil || entry.IsDir() || !strings.HasSuffix(path, ".json") {
			return err
		}
		body, err := fs.ReadFile(files, path)
		if err != nil {
			return err
		}
		for _, name := range metricName.FindAllString(string(body), -1) {
			queried++
			if !isRegistered(name, registered) {
				t.Errorf("%s queries %s, which the server does not register", path, name)
			}
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	if queried == 0 {
		t.Fatal("no metric name found in the dashboards")
	}
}
