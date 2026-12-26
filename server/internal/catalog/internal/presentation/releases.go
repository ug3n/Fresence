package presentation

import (
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// The paths the mirror is served under. Clients installed before the repository owner was renamed ask
// for the former one and take the tag only from a Location under that same path. That Location names no
// host: the former owner name on GitHub is free for anyone to register.
const (
	ReleasesPath       = "/ug3n/Fresence/releases"
	FormerReleasesPath = "/Berupor/Fresence/releases"
)

// The routes skip the client version gate: a client below the minimum needs them to update.
type releaseRoutes struct {
	prefix    string
	mirror    *application.Mirror
	downloads *platform.DownloadSlots
	log       *slog.Logger
}

func LatestReleaseRoute(prefix string) func(*application.Mirror, *slog.Logger) platform.Route {
	return func(mirror *application.Mirror, log *slog.Logger) platform.Route {
		r := releaseRoutes{prefix: prefix, mirror: mirror, log: log}
		return platform.Route{Pattern: "GET " + prefix + "/latest", Handler: http.HandlerFunc(r.latest)}
	}
}

func LatestAssetRoute(prefix string) func(*application.Mirror, *platform.DownloadSlots, *slog.Logger) platform.Route {
	return assetRoute(prefix + "/latest/download/{asset}")
}

func TagAssetRoute(prefix string) func(*application.Mirror, *platform.DownloadSlots, *slog.Logger) platform.Route {
	return assetRoute(prefix + "/download/{tag}/{asset}")
}

func assetRoute(path string) func(*application.Mirror, *platform.DownloadSlots, *slog.Logger) platform.Route {
	return func(mirror *application.Mirror, downloads *platform.DownloadSlots, log *slog.Logger) platform.Route {
		r := releaseRoutes{mirror: mirror, downloads: downloads, log: log}
		return platform.Route{Pattern: "GET " + path, Handler: http.HandlerFunc(r.asset)}
	}
}

func (rt releaseRoutes) latest(w http.ResponseWriter, r *http.Request) {
	location, err := rt.mirror.LatestLocation(r.Context())
	if err == nil {
		location, err = underPrefix(location, rt.prefix)
	}
	if err != nil {
		rt.fail(w, r, err)
		return
	}
	w.Header().Set("Location", location)
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(http.StatusFound)
}

// underPrefix moves the releases path of GitHub's redirect under prefix.
func underPrefix(location, prefix string) (string, error) {
	u, err := url.Parse(location)
	if err != nil {
		return "", fmt.Errorf("release location: %w", err)
	}
	_, rest, found := strings.Cut(u.Path, "/releases")
	if !found {
		return "", fmt.Errorf("release location %q has no releases path: %w", location, application.ErrUpstream)
	}
	u.Path, u.RawPath = prefix+rest, ""
	if prefix == FormerReleasesPath {
		u.Scheme, u.Host = "", ""
	}
	return u.String(), nil
}

func (rt releaseRoutes) asset(w http.ResponseWriter, r *http.Request) {
	networks := rt.downloads.Networks(r)
	release, ok := rt.downloads.Acquire(networks)
	if !ok {
		limited(w)
		return
	}
	defer release()
	name := r.PathValue("asset")
	asset, err := rt.mirror.Asset(r.Context(), networks, r.PathValue("tag"), name, r.Method == http.MethodHead)
	if err != nil {
		rt.fail(w, r, err)
		return
	}
	defer asset.Body.Close()
	h := w.Header()
	h.Set("Content-Type", "application/octet-stream")
	h.Set("Content-Disposition", "attachment; filename="+strconv.Quote(name))
	if asset.Length >= 0 {
		h.Set("Content-Length", strconv.FormatInt(asset.Length, 10))
	}
	if err := rt.downloads.Copy(w, asset.Body); err != nil {
		switch {
		case errors.Is(err, os.ErrDeadlineExceeded):
			rt.log.WarnContext(r.Context(), "catalog_release_client_stalled", "path", r.URL.Path, "stall_s", rt.downloads.Stall().Seconds())
		case errors.As(err, new(platform.DownloadSourceError)):
			rt.log.WarnContext(r.Context(), "catalog_release_stream_failed", "path", r.URL.Path, "error", err.Error())
		}
		panic(http.ErrAbortHandler)
	}
}

func limited(w http.ResponseWriter) {
	w.Header().Set("Retry-After", "10")
	http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_RELEASE_DOWNLOAD_RATE_LIMITED), http.StatusTooManyRequests)
}

func (rt releaseRoutes) fail(w http.ResponseWriter, r *http.Request, err error) {
	if errors.Is(err, application.ErrReleaseNotFound) {
		http.NotFound(w, r)
		return
	}
	if errors.Is(err, application.ErrReleaseLimited) {
		limited(w)
		return
	}
	rt.log.WarnContext(r.Context(), "catalog_release_upstream_failed", "path", r.URL.Path, "error", err.Error())
	http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_RELEASE_UNAVAILABLE), http.StatusBadGateway)
}
