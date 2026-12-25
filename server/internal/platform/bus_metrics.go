package platform

import (
	"context"
	"log/slog"
	"time"

	"github.com/prometheus/client_golang/prometheus"
)

// Shorter than a scrape timeout together with the outbox read, which also waits out an outage.
const backlogReadTimeout = 2 * time.Second

type consumerMetrics struct {
	handled  *prometheus.CounterVec
	retries  *prometheus.CounterVec
	dead     *prometheus.CounterVec
	duration *prometheus.HistogramVec
}

func newConsumerMetrics(registry *prometheus.Registry, subs []Subscription) consumerMetrics {
	counter := func(name, help string) *prometheus.CounterVec {
		return prometheus.NewCounterVec(prometheus.CounterOpts{Name: name, Help: help}, []string{"consumer"})
	}
	m := consumerMetrics{
		handled: counter("fresence_bus_handled_total", "Event deliveries handled, by consumer."),
		retries: counter("fresence_bus_retries_total", "Failed event deliveries that will be retried, by consumer."),
		dead:    counter("fresence_bus_dead_total", "Events given up: undecodable, or still failing when the stream drops them."),
		duration: prometheus.NewHistogramVec(prometheus.HistogramOpts{
			Name: "fresence_bus_handle_seconds", Help: "Time to apply one delivery, failed ones included.", Buckets: rpcDurationBuckets,
		}, []string{"consumer"}),
	}
	registry.MustRegister(m.handled, m.retries, m.dead, m.duration)
	// increase() misses the first event of a series that did not exist before it.
	for _, sub := range subs {
		m.handled.WithLabelValues(sub.Name)
		m.retries.WithLabelValues(sub.Name)
		m.dead.WithLabelValues(sub.Name)
		m.duration.WithLabelValues(sub.Name)
	}
	return m
}

// consumerBacklog asks JetStream on every scrape, so a consumer that no replica serves still reports.
type consumerBacklog struct {
	bus     *Bus
	subs    []Subscription
	log     *slog.Logger
	backlog *prometheus.Desc
}

func newConsumerBacklog(bus *Bus, subs []Subscription, log *slog.Logger) *consumerBacklog {
	return &consumerBacklog{
		bus: bus, subs: subs, log: log,
		backlog: prometheus.NewDesc("fresence_bus_backlog",
			"Events a consumer has not acked yet: undelivered, in handling and waiting for a retry.", []string{"consumer"}, nil),
	}
}

func (c *consumerBacklog) Describe(ch chan<- *prometheus.Desc) { ch <- c.backlog }

func (c *consumerBacklog) Collect(ch chan<- prometheus.Metric) {
	ctx, cancel := context.WithTimeout(context.Background(), backlogReadTimeout)
	defer cancel()
	for _, sub := range c.subs {
		consumer, err := c.bus.JetStream().Consumer(ctx, StreamName, sub.Name)
		if err != nil {
			c.log.Warn("bus_backlog_read_failed", "consumer", sub.Name, "error", err.Error())
			return
		}
		info := consumer.CachedInfo()
		ch <- prometheus.MustNewConstMetric(c.backlog, prometheus.GaugeValue, float64(info.NumPending)+float64(info.NumAckPending), sub.Name)
	}
}
