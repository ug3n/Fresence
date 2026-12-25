package application

import (
	"context"
	"log/slog"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

const scrapeQueryTimeout = 5 * time.Second

// LogCensus exports how full the room logs are.
type LogCensus struct {
	store      Store
	totalLimit int64
	log        *slog.Logger
	stored     *prometheus.Desc
	limit      *prometheus.Desc
}

// NewLogCensus registers fresence_room_log_stored_bytes and, on a server with a cap on all room logs,
// fresence_room_log_total_limit_bytes. The bytes are read from the database on every scrape, so replicas agree.
func NewLogCensus(registry *prometheus.Registry, store Store, settings Settings, log *slog.Logger) *LogCensus {
	c := &LogCensus{
		store: store, totalLimit: settings.TotalLogLimit, log: log,
		stored: prometheus.NewDesc("fresence_room_log_stored_bytes", "Size of all room logs and pending Welcomes.", nil, nil),
		limit:  prometheus.NewDesc("fresence_room_log_total_limit_bytes", "Cap on all room logs.", nil, nil),
	}
	registry.MustRegister(c)
	return c
}

func (c *LogCensus) Describe(ch chan<- *prometheus.Desc) {
	ch <- c.stored
	ch <- c.limit
}

func (c *LogCensus) Collect(ch chan<- prometheus.Metric) {
	if c.totalLimit > 0 {
		ch <- prometheus.MustNewConstMetric(c.limit, prometheus.GaugeValue, float64(c.totalLimit))
	}
	ctx, cancel := context.WithTimeout(context.Background(), scrapeQueryTimeout)
	defer cancel()
	stored, err := c.store.TotalLogBytes(ctx)
	if err != nil {
		c.log.Warn("room_log_stored_bytes_failed", "error", err.Error())
		return
	}
	ch <- prometheus.MustNewConstMetric(c.stored, prometheus.GaugeValue, float64(stored))
}
