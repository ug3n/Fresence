package platform

import (
	"net/http"
	"strconv"
	"time"

	"github.com/felixge/httpsnoop"
	"github.com/prometheus/client_golang/prometheus"
)

// Wider than the RPC buckets: a transfer takes as long as the file and the client's network make it.
var routeDurationBuckets = []float64{0.01, 0.05, 0.1, 0.5, 1, 2.5, 5, 10, 30, 60, 300}

type routeMetrics struct {
	requests *prometheus.CounterVec
	duration *prometheus.HistogramVec
}

func newRouteMetrics(registry *prometheus.Registry) routeMetrics {
	m := routeMetrics{
		requests: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "fresence_http_requests_total", Help: "Finished requests of raw HTTP routes by route pattern and status class.",
		}, []string{"route", "status"}),
		duration: prometheus.NewHistogramVec(prometheus.HistogramOpts{
			Name: "fresence_http_request_duration_seconds", Help: "Duration of requests of raw HTTP routes by route pattern.",
			Buckets: routeDurationBuckets,
		}, []string{"route"}),
	}
	registry.MustRegister(m.requests, m.duration)
	return m
}

func (m routeMetrics) measure(r Route) Route {
	// increase() misses the first request of a series that did not exist before it.
	for _, status := range []int{http.StatusOK, http.StatusBadRequest, http.StatusInternalServerError} {
		m.requests.WithLabelValues(r.Pattern, statusClass(status))
	}
	next := r.Handler
	r.Handler = http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		start := time.Now()
		captured := httpsnoop.Metrics{Code: http.StatusOK}
		returned := false
		defer func() {
			if !returned {
				captured.Code = http.StatusInternalServerError
			}
			m.requests.WithLabelValues(r.Pattern, statusClass(captured.Code)).Inc()
			m.duration.WithLabelValues(r.Pattern).Observe(time.Since(start).Seconds())
		}()
		captured.CaptureMetrics(w, func(w http.ResponseWriter) { next.ServeHTTP(w, req) })
		returned = true
	})
	return r
}

func statusClass(status int) string {
	return strconv.Itoa(status/100) + "xx"
}
