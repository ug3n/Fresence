package application

import (
	"context"
	"log/slog"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

const scrapeQueryTimeout = 5 * time.Second

// Census exports how full the media storage is.
type Census struct {
	store      Store
	totalLimit int64
	freed      *Freed
	log        *slog.Logger
	stored     *prometheus.Desc
	limit      *prometheus.Desc
}

// NewCensus registers fresence_media_stored_bytes and, on a server with a cap on the media of all accounts,
// fresence_media_total_limit_bytes. The bytes are summed on every scrape as the cap counts them, so the two
// compare; the removed ones are those of this replica.
func NewCensus(registry *prometheus.Registry, store Store, settings Settings, freed *Freed, log *slog.Logger) *Census {
	c := &Census{
		store: store, totalLimit: settings.TotalLimit, freed: freed, log: log,
		stored: prometheus.NewDesc("fresence_media_stored_bytes", "Bytes of stored and reserved media as the cap counts them.", nil, nil),
		limit:  prometheus.NewDesc("fresence_media_total_limit_bytes", "Cap on the media of all accounts.", nil, nil),
	}
	registry.MustRegister(c)
	return c
}

func (c *Census) Describe(ch chan<- *prometheus.Desc) {
	ch <- c.stored
	ch <- c.limit
}

func (c *Census) Collect(ch chan<- prometheus.Metric) {
	if c.totalLimit > 0 {
		ch <- prometheus.MustNewConstMetric(c.limit, prometheus.GaugeValue, float64(c.totalLimit))
	}
	ctx, cancel := context.WithTimeout(context.Background(), scrapeQueryTimeout)
	defer cancel()
	stored, err := c.store.UsedBytesTotal(ctx)
	if err != nil {
		c.log.Warn("media_stored_bytes_failed", "error", err.Error())
		return
	}
	_, removed := c.freed.bytes(nil)
	ch <- prometheus.MustNewConstMetric(c.stored, prometheus.GaugeValue, float64(stored+removed))
}
