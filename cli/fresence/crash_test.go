//go:build linux

package main

import (
	"net/url"
	"strings"
	"testing"
)

func TestACrashIsReportedAsABugWithItsPlace(t *testing.T) {
	t.Parallel()
	var none []string
	err := guarded(func() error {
		_ = none[len(none)]
		return nil
	})
	got := errorReply(output{}, []string{"get"}, err)
	first, rest, _ := strings.Cut(got, "\n")
	if !strings.HasPrefix(first, "fresence: crashed at crash_test.go:") || !strings.Contains(first, "index out of range") {
		t.Fatalf("%q", got)
	}
	_, link, _ := strings.Cut(strings.TrimSpace(rest), "\n")
	report, parseErr := url.Parse(link)
	if parseErr != nil || !strings.HasPrefix(report.Query().Get("logs"), "fresence get: crashed at crash_test.go:") {
		t.Fatalf("%q %v", link, parseErr)
	}
	if strings.Contains(got, "goroutine") {
		t.Fatalf("a bare trace: %q", got)
	}
}
