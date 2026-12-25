package application

import (
	"github.com/prometheus/client_golang/prometheus"
)

const (
	lagGroupLog   = "group_log"
	lagChain      = "chain"
	lagMembership = "membership"
)

var lagBuckets = []float64{0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2, 5, 10, 30}

type streamMetrics struct {
	lag *prometheus.HistogramVec
}

// newStreamMetrics registers the stream metrics of one replica; open reports the streams it holds now.
func newStreamMetrics(registry *prometheus.Registry, open func() float64) streamMetrics {
	m := streamMetrics{
		lag: prometheus.NewHistogramVec(prometheus.HistogramOpts{
			Name: "fresence_delivery_lag_seconds", Help: "Time from the commit of an event to its write onto a stream, by event kind.", Buckets: lagBuckets,
		}, []string{"kind"}),
	}
	registry.MustRegister(m.lag, prometheus.NewGaugeFunc(prometheus.GaugeOpts{
		Name: "fresence_streams_open", Help: "Streams open on this replica.",
	}, open))
	for _, kind := range []string{lagGroupLog, lagChain, lagMembership} {
		m.lag.WithLabelValues(kind)
	}
	return m
}
