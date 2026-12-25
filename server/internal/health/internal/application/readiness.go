package application

import (
	"context"
	"log/slog"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const checkTimeout = time.Second

type Readiness struct {
	checks []platform.ReadinessCheck
	log    *slog.Logger
}

func NewReadiness(checks []platform.ReadinessCheck, log *slog.Logger) *Readiness {
	return &Readiness{checks: checks, log: log}
}

type checkResult struct {
	name string
	err  error
}

// Ready runs every check in parallel and answers within checkTimeout even if one hangs.
func (r *Readiness) Ready(ctx context.Context) bool {
	ctx, cancel := context.WithTimeout(ctx, checkTimeout)
	defer cancel()
	results := make(chan checkResult, len(r.checks))
	for _, c := range r.checks {
		go func() { results <- checkResult{name: c.Name, err: c.Check(ctx)} }()
	}
	ready := true
	for range r.checks {
		select {
		case res := <-results:
			if res.err != nil {
				r.log.WarnContext(ctx, "readiness_check_failed", "dependency", res.name, "error", res.err.Error())
				ready = false
			}
		case <-ctx.Done():
			r.log.WarnContext(ctx, "readiness_check_timed_out", "timeout_ms", checkTimeout.Milliseconds())
			return false
		}
	}
	return ready
}
