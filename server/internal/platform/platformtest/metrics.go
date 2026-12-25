package platformtest

import (
	"maps"
	"testing"

	"github.com/prometheus/client_golang/prometheus"
	dto "github.com/prometheus/client_model/go"
)

func series(tb testing.TB, registry *prometheus.Registry, name string, labels map[string]string) *dto.Metric {
	tb.Helper()
	families, err := registry.Gather()
	if err != nil {
		tb.Fatal(err)
	}
	for _, f := range families {
		if f.GetName() != name {
			continue
		}
		for _, m := range f.GetMetric() {
			got := map[string]string{}
			for _, l := range m.GetLabel() {
				got[l.GetName()] = l.GetValue()
			}
			if maps.Equal(got, labels) {
				return m
			}
		}
	}
	return nil
}

// Sample is the value of the gauge or counter series with exactly these labels, and whether there is one.
func Sample(tb testing.TB, registry *prometheus.Registry, name string, labels map[string]string) (float64, bool) {
	tb.Helper()
	m := series(tb, registry, name, labels)
	switch {
	case m == nil:
		return 0, false
	case m.GetGauge() != nil:
		return m.GetGauge().GetValue(), true
	default:
		return m.GetCounter().GetValue(), true
	}
}

// Observations is the number of observations and their sum in the histogram series with exactly these labels.
func Observations(tb testing.TB, registry *prometheus.Registry, name string, labels map[string]string) (count uint64, sum float64, ok bool) {
	tb.Helper()
	m := series(tb, registry, name, labels)
	if m == nil {
		return 0, 0, false
	}
	return m.GetHistogram().GetSampleCount(), m.GetHistogram().GetSampleSum(), true
}
