package presentation

import (
	"bufio"
	"encoding/hex"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"strconv"
	"time"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const objectsPattern = "GET /media/objects/{id}"

const (
	// downloadsPerNetwork is 16 devices behind one address: a client runs 2 downloads at once
	// (PARALLEL_DOWNLOADS of the client's Media.kt).
	downloadsPerNetwork = 32
	downloadsInAll      = 128
)

type DownloadSettings struct {
	// WriteStall ends a download whose client takes no bytes for this long; zero is platform.DefaultWriteStall.
	WriteStall time.Duration
	// Pace is the least a download may be taken at; zero is the default of platform.DownloadSlots.
	Pace platform.Pace
}

type downloadRoute struct {
	media *application.Media
	slots *platform.DownloadSlots
	log   *slog.Logger
}

// DownloadRoute streams an object to whoever holds a signed URL: the signature is the credential, so the
// route is not behind authentication.
func DownloadRoute(
	guard *platform.RawGuard, media *application.Media, address platform.ClientAddress, s DownloadSettings, log *slog.Logger,
) platform.Route {
	slots := platform.NewDownloadSlots(address, downloadsPerNetwork, downloadsInAll, s.WriteStall, s.Pace)
	return platform.Route{Pattern: objectsPattern, Handler: guard.Open(downloadRoute{media: media, slots: slots, log: log})}
}

func (d downloadRoute) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	release, ok := d.slots.Acquire(d.slots.Networks(r))
	if !ok {
		w.Header().Set("Retry-After", "10")
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_MEDIA_DOWNLOAD_RATE_LIMITED), http.StatusTooManyRequests)
		return
	}
	defer release()
	id, err := hex.DecodeString(r.PathValue("id"))
	if err != nil || len(id) == 0 || hex.EncodeToString(id) != r.PathValue("id") {
		http.NotFound(w, r)
		return
	}
	exp, err := strconv.ParseInt(r.URL.Query().Get("exp"), 10, 64)
	if err != nil {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	if r.Method == http.MethodHead {
		d.head(w, r, id, exp)
		return
	}
	d.get(w, r, id, exp)
}

func (d downloadRoute) head(w http.ResponseWriter, r *http.Request, id []byte, exp int64) {
	size, err := d.media.Size(r.Context(), id, exp, r.URL.Query().Get("sig"))
	if err != nil {
		d.fail(w, r, id, err)
		return
	}
	objectHeaders(w.Header(), size)
}

func (d downloadRoute) get(w http.ResponseWriter, r *http.Request, id []byte, exp int64) {
	blob, err := d.media.Open(r.Context(), id, exp, r.URL.Query().Get("sig"), r.Header.Get("Range"))
	if err != nil {
		d.fail(w, r, id, err)
		return
	}
	defer blob.Body.Close()
	// A bucket that fails before the first byte still gets an error status.
	body := bufio.NewReader(blob.Body)
	if _, err := body.Peek(1); err != nil && !errors.Is(err, io.EOF) {
		d.fail(w, r, id, err)
		return
	}
	objectHeaders(w.Header(), blob.Length)
	status := http.StatusOK
	if blob.ContentRange != "" {
		w.Header().Set("Content-Range", blob.ContentRange)
		status = http.StatusPartialContent
	}
	w.WriteHeader(status)
	if err := d.slots.Copy(w, body); err != nil {
		d.log.WarnContext(r.Context(), "media_download_interrupted", "media_id", hex.EncodeToString(id), "error", err.Error())
	}
}

func objectHeaders(h http.Header, length int64) {
	h.Set("Content-Type", "application/octet-stream")
	h.Set("X-Content-Type-Options", "nosniff")
	h.Set("Cache-Control", "private, no-store")
	h.Set("Accept-Ranges", "bytes")
	h.Set("Content-Length", strconv.FormatInt(length, 10))
}

func (d downloadRoute) fail(w http.ResponseWriter, r *http.Request, id []byte, err error) {
	switch {
	case errors.Is(err, domain.ErrSignature):
		http.Error(w, "forbidden", http.StatusForbidden)
	case errors.Is(err, application.ErrNotFound), errors.Is(err, application.ErrBlobNotFound):
		http.NotFound(w, r)
	case errors.Is(err, application.ErrRangeInvalid):
		http.Error(w, "range not satisfiable", http.StatusRequestedRangeNotSatisfiable)
	default:
		d.log.ErrorContext(r.Context(), "media_download_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
		http.Error(w, "internal error", http.StatusInternalServerError)
	}
}
