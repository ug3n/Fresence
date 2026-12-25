// Command fresence-ops runs the work that does not belong to the product server: the Sentry to GitHub
// feedback sync and the public status route the app polls with a report id.
package main

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"golang.org/x/sync/errgroup"

	"github.com/ug3n/Fresence/server/internal/feedback"
)

// The image build sets repo with -ldflags "-X main.repo=owner/name".
var repo string

const (
	sentryOrg     = "fresence"
	projectOwner  = "ug3n"
	projectNumber = 11

	readHeaderTimeout = 5 * time.Second
	exchangeTimeout   = 15 * time.Second
	idleTimeout       = time.Minute
	shutdownTimeout   = 10 * time.Second
)

type config struct {
	addr        string
	dbPath      string
	logLevel    slog.Level
	sentryToken string
	githubToken string
	repo        string
}

var (
	errNoDB   = errors.New("FRESENCE_OPS_DB: not set")
	errNoRepo = errors.New("FRESENCE_FEEDBACK_REPO: not set, and the Sentry sync needs it")
)

func loadConfig(getenv func(string) string) (config, error) {
	cfg := config{
		addr:        cmp.Or(getenv("FRESENCE_OPS_ADDR"), ":8081"),
		dbPath:      getenv("FRESENCE_OPS_DB"),
		sentryToken: getenv("FRESENCE_SENTRY_TOKEN"),
		githubToken: getenv("FRESENCE_GITHUB_TOKEN"),
		repo:        cmp.Or(getenv("FRESENCE_FEEDBACK_REPO"), repo),
	}
	if cfg.dbPath == "" {
		return cfg, errNoDB
	}
	if cfg.sentryToken != "" && cfg.repo == "" {
		return cfg, errNoRepo
	}
	if err := cfg.logLevel.UnmarshalText([]byte(cmp.Or(getenv("FRESENCE_LOG_LEVEL"), "info"))); err != nil {
		return cfg, fmt.Errorf("FRESENCE_LOG_LEVEL: %w", err)
	}
	return cfg, nil
}

func main() {
	cfg, err := loadConfig(os.Getenv)
	if err != nil {
		slog.Error("ops_config_invalid", "error", err.Error())
		os.Exit(1)
	}
	log := slog.New(slog.NewJSONHandler(os.Stderr, &slog.HandlerOptions{Level: cfg.logLevel}))
	ctx, cancel := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer cancel()
	ln, err := new(net.ListenConfig).Listen(ctx, "tcp", cfg.addr)
	if err != nil {
		log.Error("ops_listen_failed", "addr", cfg.addr, "error", err.Error())
		os.Exit(1)
	}
	if err := run(ctx, cfg, log, ln); err != nil {
		log.Error("ops_failed", "error", err.Error())
		os.Exit(1)
	}
}

// run serves the status route on ln and, with a Sentry token, runs the sync, until ctx ends.
func run(ctx context.Context, cfg config, log *slog.Logger, ln net.Listener) error {
	reports, err := feedback.OpenSQLite(ctx, cfg.dbPath)
	if err != nil {
		return fmt.Errorf("open store: %w", err)
	}
	defer reports.Close()

	mux := http.NewServeMux()
	mux.Handle(feedback.StatusRoute, feedback.StatusHandler(reports, log))
	srv := &http.Server{
		Handler:           mux,
		ReadHeaderTimeout: readHeaderTimeout,
		ReadTimeout:       exchangeTimeout,
		WriteTimeout:      exchangeTimeout,
		IdleTimeout:       idleTimeout,
	}

	g, ctx := errgroup.WithContext(ctx)
	g.Go(func() error {
		log.InfoContext(ctx, "ops_started", "addr", ln.Addr().String())
		if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			return fmt.Errorf("serve: %w", err)
		}
		return nil
	})
	g.Go(func() error {
		<-ctx.Done()
		stop, cancel := context.WithTimeout(context.WithoutCancel(ctx), shutdownTimeout)
		defer cancel()
		if err := srv.Shutdown(stop); err != nil {
			return errors.Join(fmt.Errorf("shutdown: %w", err), srv.Close())
		}
		return nil
	})
	if cfg.sentryToken != "" {
		syncer := feedback.New(feedback.Config{
			SentryOrg:     sentryOrg,
			SentryToken:   cfg.sentryToken,
			GitHubToken:   cfg.githubToken,
			Repo:          cfg.repo,
			ProjectOwner:  projectOwner,
			ProjectNumber: projectNumber,
		}, reports, time.Now, log)
		g.Go(func() error {
			syncer.Run(ctx)
			return nil
		})
	}
	if err := g.Wait(); err != nil {
		return fmt.Errorf("ops: %w", err)
	}
	return nil
}
