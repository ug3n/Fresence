package platform

import (
	"context"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"
)

type ReadinessCheck struct {
	Name  string
	Check func(ctx context.Context) error
}

type readinessChecks struct {
	fx.Out

	Postgres ReadinessCheck `group:"readiness"`
	Bus      ReadinessCheck `group:"readiness"`
}

func newReadinessChecks(pool *pgxpool.Pool, bus *Bus) readinessChecks {
	return readinessChecks{
		Postgres: ReadinessCheck{Name: "postgres", Check: func(ctx context.Context) error { return PingPool(ctx, pool) }},
		Bus:      ReadinessCheck{Name: "nats", Check: bus.Ping},
	}
}
