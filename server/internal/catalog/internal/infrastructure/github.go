package infrastructure

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"sync/atomic"
	"time"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
)

const (
	releasesPath         = "/ug3n/Fresence/releases"
	releaseLookupTimeout = 3 * time.Second
	releaseHeaderTimeout = 15 * time.Second
	releaseIdleTimeout   = 60 * time.Second
)

// GitHub reads the releases of the public repository. Assets stream, so the client carries no total
// timeout, only one for the response headers and an idle limit between body reads.
type GitHub struct {
	base     string
	lookup   *http.Client
	download *http.Client
	idle     time.Duration
}

func NewGitHub(base string) *GitHub {
	transport := http.DefaultTransport.(*http.Transport).Clone() //nolint:forcetypeassert // the default transport is an *http.Transport
	transport.ResponseHeaderTimeout = releaseHeaderTimeout
	return &GitHub{
		base:     base,
		lookup:   &http.Client{Timeout: releaseLookupTimeout, CheckRedirect: noRedirect},
		download: &http.Client{Transport: transport},
		idle:     releaseIdleTimeout,
	}
}

func noRedirect(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }

func (g *GitHub) LatestLocation(ctx context.Context) (string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodHead, g.base+releasesPath+"/latest", nil)
	if err != nil {
		return "", fmt.Errorf("build release lookup: %w", err)
	}
	resp, err := g.lookup.Do(req) //nolint:gosec // G704: the host comes from config, the path is fixed
	if err != nil {
		return "", fmt.Errorf("release lookup: %w: %w", application.ErrUpstream, err)
	}
	defer resp.Body.Close()
	location := resp.Header.Get("Location")
	if resp.StatusCode != http.StatusFound || location == "" {
		return "", statusError(resp.StatusCode)
	}
	return location, nil
}

func (g *GitHub) Asset(ctx context.Context, tag, name string, head bool) (application.Asset, error) {
	path := releasesPath + "/latest/download/" + name
	if tag != "" {
		path = releasesPath + "/download/" + tag + "/" + name
	}
	method := http.MethodGet
	if head {
		method = http.MethodHead
	}
	//nolint:gosec // G704: the host comes from config, the tag and name were matched against patterns
	ctx, cancel := context.WithCancel(ctx)
	req, err := http.NewRequestWithContext(ctx, method, g.base+path, nil)
	if err != nil {
		cancel()
		return application.Asset{}, fmt.Errorf("build release download: %w", err)
	}
	resp, err := g.download.Do(req) //nolint:gosec // G704: same request as above
	if err != nil {
		cancel()
		return application.Asset{}, fmt.Errorf("release download: %w: %w", application.ErrUpstream, err)
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		cancel()
		return application.Asset{}, statusError(resp.StatusCode)
	}
	body := &idleBody{body: resp.Body, cancel: cancel, idle: g.idle}
	return application.Asset{Body: body, Length: resp.ContentLength}, nil
}

// idleBody aborts the upstream request when a Read gets no bytes for idle. The timer runs only while a
// Read waits on GitHub, so a slow client of ours does not trip it.
type idleBody struct {
	body   io.ReadCloser
	cancel context.CancelFunc
	idle   time.Duration
	fired  atomic.Bool
}

func (b *idleBody) Read(p []byte) (int, error) {
	timer := time.AfterFunc(b.idle, func() {
		b.fired.Store(true)
		b.cancel()
	})
	n, err := b.body.Read(p)
	timer.Stop()
	if err != nil && b.fired.Load() {
		return n, fmt.Errorf("no bytes from github for %s: %w", b.idle, application.ErrUpstream)
	}
	return n, err //nolint:wrapcheck // io.Copy compares the error with io.EOF, so it passes through unchanged
}

func (b *idleBody) Close() error {
	b.cancel()
	return b.body.Close() //nolint:wrapcheck // closing a response body, nothing to add
}

func statusError(status int) error {
	if status == http.StatusNotFound {
		return application.ErrReleaseNotFound
	}
	return fmt.Errorf("github answered %d: %w", status, application.ErrUpstream)
}
