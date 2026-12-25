package application

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"golang.org/x/time/rate"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	latestTTL   = 5 * time.Minute
	latestPause = 30 * time.Second
	// missTTL is also the longest a file published right after it was asked for stays not found.
	missTTL    = 2 * time.Minute
	missCap    = 1024
	missBurst  = 20
	missRefill = 10 * time.Second
	// An update asks for a few files, so a whole office behind one address fits.
	openBurst  = 60
	openRefill = 2 * time.Second
)

// Mirror serves GitHub Releases through our host, so clients that cannot reach GitHub can still update.
type Mirror struct {
	releases Releases
	clock    platform.Clock
	log      *slog.Logger
	// lookups is what a network may spend on files GitHub turns out not to have.
	lookups *platform.NetworkLimiter
	// opens is what a network may ask GitHub for in all.
	opens *platform.NetworkLimiter

	mu     sync.Mutex
	latest latestAnswer
	misses map[string]time.Time
	// missed holds the keys of misses in the order they were added, to drop the oldest one.
	missed [missCap]string
	next   int
}

type latestAnswer struct {
	// location is the last one GitHub gave and outlives failed lookups.
	location string
	err      error
	until    time.Time
	// lookup is closed when the lookup in flight ends; nil without one.
	lookup chan struct{}
}

func NewMirror(releases Releases, clock platform.Clock, log *slog.Logger) *Mirror {
	return &Mirror{
		releases: releases, clock: clock, log: log,
		lookups: platform.NewNetworkLimiter(clock, rate.Every(missRefill), missBurst),
		opens:   platform.NewNetworkLimiter(clock, rate.Every(openRefill), openBurst),
		misses:  map[string]time.Time{},
	}
}

// LatestLocation asks GitHub once per latestTTL, one lookup for all callers. While a lookup runs or
// after one fails the last location is served.
func (m *Mirror) LatestLocation(ctx context.Context) (string, error) {
	m.mu.Lock()
	l := &m.latest
	var wait chan struct{}
	switch {
	case l.lookup != nil:
		if l.location == "" {
			wait = l.lookup
		}
	case !m.clock.Now().Before(l.until):
		l.lookup = make(chan struct{})
		wait = l.lookup
		go m.lookUpLatest(context.WithoutCancel(ctx), l.lookup)
	}
	m.mu.Unlock()
	if wait != nil {
		select {
		case <-wait:
		case <-ctx.Done():
			return "", fmt.Errorf("latest release: %w", ctx.Err())
		}
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if l.location != "" {
		return l.location, nil
	}
	return "", l.err
}

func (m *Mirror) lookUpLatest(ctx context.Context, done chan struct{}) {
	location, err := m.releases.LatestLocation(ctx)
	m.mu.Lock()
	defer m.mu.Unlock()
	l := &m.latest
	if err != nil {
		l.err, l.until = fmt.Errorf("latest release: %w", err), m.clock.Now().Add(latestPause)
		if l.location != "" {
			m.log.WarnContext(ctx, "catalog_release_latest_stale", "error", err.Error())
		}
	} else {
		l.location, l.err, l.until = location, nil, m.clock.Now().Add(latestTTL)
	}
	l.lookup = nil
	close(done)
}

// Asset opens a release file for the caller on networks; an empty tag is the latest release, and head
// asks for its length alone.
func (m *Mirror) Asset(ctx context.Context, networks []string, tag, name string, head bool) (Asset, error) {
	if !domain.ValidAsset(tag, name) {
		return Asset{}, ErrReleaseNotFound
	}
	key := tag + "/" + name
	if m.knownMiss(key) {
		return Asset{}, ErrReleaseNotFound
	}
	if m.lookups.Wait(networks, 1) > 0 || m.opens.Take(networks) > 0 {
		return Asset{}, ErrReleaseLimited
	}
	asset, err := m.releases.Asset(ctx, tag, name, head)
	if errors.Is(err, ErrReleaseNotFound) {
		m.lookups.Take(networks)
		m.remember(key)
	}
	if err != nil {
		return Asset{}, fmt.Errorf("release asset: %w", err)
	}
	return asset, nil
}

func (m *Mirror) knownMiss(key string) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.clock.Now().Before(m.misses[key])
}

func (m *Mirror) remember(key string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if _, held := m.misses[key]; !held {
		delete(m.misses, m.missed[m.next])
		m.missed[m.next] = key
		m.next = (m.next + 1) % missCap
	}
	m.misses[key] = m.clock.Now().Add(missTTL)
}
