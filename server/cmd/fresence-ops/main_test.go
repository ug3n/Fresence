package main

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"path/filepath"
	"testing"
	"time"
)

func TestLoadConfigNeedsTheDatabase(t *testing.T) {
	t.Parallel()
	if _, err := loadConfig(func(string) string { return "" }); err == nil {
		t.Fatal("a config without FRESENCE_OPS_DB was accepted")
	}
}

func TestLoadConfigWithASentryTokenNeedsTheFeedbackRepo(t *testing.T) {
	t.Parallel()
	env := map[string]string{"FRESENCE_OPS_DB": "ops.db", "FRESENCE_SENTRY_TOKEN": "token"}
	getenv := func(key string) string { return env[key] }
	if _, err := loadConfig(getenv); !errors.Is(err, errNoRepo) {
		t.Fatalf("a sync without a repository: got %v, want %v", err, errNoRepo)
	}

	env["FRESENCE_FEEDBACK_REPO"] = "owner/name"
	cfg, err := loadConfig(getenv)
	if err != nil {
		t.Fatal(err)
	}
	if cfg.repo != "owner/name" {
		t.Fatalf("repo: got %q, want %q", cfg.repo, "owner/name")
	}
}

func TestServesStatusAndStopsWithItsContext(t *testing.T) {
	t.Parallel()
	ln, err := new(net.ListenConfig).Listen(t.Context(), "tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	client := &http.Client{Transport: &http.Transport{DisableKeepAlives: true}}
	ctx, cancel := context.WithCancel(t.Context())
	cfg := config{dbPath: filepath.Join(t.TempDir(), "ops.db")}
	done := make(chan error, 1)
	go func() { done <- run(ctx, cfg, slog.New(slog.DiscardHandler), ln) }()

	for id, want := range map[string]int{"q83Hk2mZpW0xT7vN4cLd_A": http.StatusNotFound, "UE9B": http.StatusBadRequest} {
		req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, "http://"+ln.Addr().String()+"/feedback/"+id, nil)
		if err != nil {
			t.Fatal(err)
		}
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		_, _ = io.Copy(io.Discard, res.Body)
		res.Body.Close()
		if res.StatusCode != want {
			t.Fatalf("%s: got %d, want %d", id, res.StatusCode, want)
		}
	}

	cancel()
	select {
	case err := <-done:
		if err != nil {
			t.Fatalf("stop: %v", err)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("ops did not stop")
	}
}
