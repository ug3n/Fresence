package application

import (
	"cmp"
	"context"
	"fmt"
	"log/slog"
	"maps"
	"slices"
	"time"

	"github.com/prometheus/client_golang/prometheus"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	scrapeQueryTimeout = 5 * time.Second
	// maxVersionsPerPlatform bounds the version labels of fresence_devices_live per platform; the rest share otherVersion.
	maxVersionsPerPlatform = 8
	otherVersion           = "other"
)

// Census counts accounts and devices.
type Census struct {
	store CensusStore
	clock platform.Clock
	log   *slog.Logger
	live  *prometheus.Desc
}

// NewCensus registers fresence_devices_live. The devices are counted on every scrape, so replicas agree and a
// client without devices drops out of the series at once.
func NewCensus(registry *prometheus.Registry, store Store, clock platform.Clock, log *slog.Logger) *Census {
	c := &Census{
		store: store, clock: clock, log: log,
		live: prometheus.NewDesc("fresence_devices_live", "Devices with a live session by the client they signed in with.",
			[]string{"platform", "version"}, nil),
	}
	registry.MustRegister(c)
	return c
}

func (c *Census) Describe(ch chan<- *prometheus.Desc) { ch <- c.live }

func (c *Census) Collect(ch chan<- prometheus.Metric) {
	ctx, cancel := context.WithTimeout(context.Background(), scrapeQueryTimeout)
	defer cancel()
	groups, err := c.ActiveDevices(ctx)
	if err != nil {
		c.log.Warn("identity_live_devices_failed", "error", err.Error())
		return
	}
	for _, g := range boundVersions(groups) {
		ch <- prometheus.MustNewConstMetric(c.live, prometheus.GaugeValue, float64(g.Devices), g.Platform, g.Version)
	}
}

// Accounts counts the accounts that were not erased.
func (c *Census) Accounts(ctx context.Context) (int64, error) {
	n, err := c.store.CountAccounts(ctx)
	if err != nil {
		return 0, fmt.Errorf("count accounts: %w", err)
	}
	return n, nil
}

// ActiveDevices counts devices that hold a live session, by the client they last signed in with.
func (c *Census) ActiveDevices(ctx context.Context) ([]platform.ClientCount, error) {
	groups, err := c.store.CountActiveDevices(ctx, c.clock.Now())
	if err != nil {
		return nil, fmt.Errorf("count active devices: %w", err)
	}
	return groups, nil
}

// boundVersions keeps the maxVersionsPerPlatform most populated versions of each platform, ties by version, and
// folds the others into otherVersion, so a client minting versions cannot grow the label set. Devices without a
// version keep their empty label.
func boundVersions(groups []platform.ClientCount) []platform.ClientCount {
	sorted := slices.Clone(groups)
	slices.SortFunc(sorted, func(a, b platform.ClientCount) int {
		return cmp.Or(cmp.Compare(a.Platform, b.Platform), cmp.Compare(b.Devices, a.Devices), cmp.Compare(a.Version, b.Version))
	})
	var out []platform.ClientCount
	kept := map[string]int{}
	folded := map[string]int64{}
	for _, g := range sorted {
		if g.Version == "" || kept[g.Platform] < maxVersionsPerPlatform {
			kept[g.Platform]++
			out = append(out, g)
			continue
		}
		folded[g.Platform] += g.Devices
	}
	for _, platformName := range slices.Sorted(maps.Keys(folded)) {
		out = append(out, platform.ClientCount{Platform: platformName, Version: otherVersion, Devices: folded[platformName]})
	}
	return out
}
