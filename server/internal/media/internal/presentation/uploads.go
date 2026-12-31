package presentation

import (
	"bytes"
	"cmp"
	"context"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"sync/atomic"
	"time"

	tus "github.com/tus/tusd/v2/pkg/handler"
	xslog "golang.org/x/exp/slog"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	uploadsPath   = "/media/uploads/"
	mediaIDHeader = "Media-Id"
	// actedOnHeader lists the gateKeys the server obeyed: a client that misses one of its own talks to a server that
	// would store a closed photo open.
	actedOnHeader = "Media-Acted-On"

	opensForKey     = "opens-for"
	answersKey      = "answers"
	answersOwnerKey = "answers-owner"

	tokenPrefix   = "~"
	maxTokenBytes = 64
	// Fifty rooms and a token of maxTokenBytes take about 3.2 KiB.
	maxMetadataHeader = 4 << 10
	// uploadsPerAccount is the 4 open uploads of an account, each with a PATCH and its HEAD, and 4 for retries.
	uploadsPerAccount = 12
	uploadsPerNetwork = 32
	uploadsInAll      = 128
	// finishAfterLeaving lets a write to the bucket end after its client left: tusd deletes an incomplete part before
	// it writes the longer one, and cancels its calls this long after the client is gone, 10 s by default.
	finishAfterLeaving = 2 * time.Minute
)

// A request that holds a slot brings its body at this pace at least.
var defaultUploadPace = platform.Pace{Rate: 8 << 10, Window: 30 * time.Second}

func tusRefusal(reason errorsv1.ErrorReason, message string, status int) tus.Error {
	return tus.NewError(platform.WireReason(reason), message, status)
}

// tus error codes, which clients read from the plain-text response body.
var (
	errTusTooSlow      = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_TOO_SLOW, "the body arrives too slowly", http.StatusServiceUnavailable)
	errTusUnauthorized = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_UNAUTHORIZED, "invalid credentials", http.StatusUnauthorized)
	errTusDeferred     = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_LENGTH_REQUIRED, "Upload-Length must be set at creation", http.StatusBadRequest)
	errTusKind         = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_KIND_INVALID, "metadata kind is photo, clip or picture", http.StatusBadRequest)
	errTusNoTTL        = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TTL_INVALID, "a picture takes no ttl", http.StatusBadRequest)
	errTusPictureRooms = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_ROOMS_INVALID, "metadata rooms lists at most 50 base64url room ids", http.StatusBadRequest)
	errTusPictureLarge = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TOO_LARGE, "a picture is at most "+strconv.Itoa(domain.MaxPictureBytes>>20)+" MiB", http.StatusRequestEntityTooLarge)
	errTusPictureQuota = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_QUOTA, "the picture quota of 16 MiB is used", http.StatusTooManyRequests)
	errTusRooms        = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_ROOMS_INVALID, "metadata rooms lists one to 50 base64url room ids", http.StatusBadRequest)
	errTusTTL          = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TTL_INVALID, "metadata ttl is seconds, at most 7 days", http.StatusBadRequest)
	errTusEmpty        = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_EMPTY, "an upload has at least one byte", http.StatusBadRequest)
	errTusTooLarge     = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TOO_LARGE, "an object is at most "+strconv.Itoa(domain.MaxObjectBytes>>20)+" MiB", http.StatusRequestEntityTooLarge)
	errTusQuota        = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_QUOTA, "the account quota of 100 MiB is used", http.StatusTooManyRequests)
	errTusServerQuota  = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_SERVER_QUOTA, "the server has no room for more media", http.StatusTooManyRequests)
	errTusNotMember    = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_NOT_MEMBER, "the account is not a member of every named room", http.StatusNotFound)
	errTusUploadQuota  = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_QUOTA, "the account has 4 unfinished uploads", http.StatusTooManyRequests)
	errTusUploadRate   = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_QUOTA, "the account creates uploads too fast", http.StatusTooManyRequests)
	errTusToken        = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TOKEN_INVALID, "metadata token is 1 to 64 bytes in hex", http.StatusBadRequest)
	errTusTokenInUse   = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_TOKEN_IN_USE, "an upload with this token exists", http.StatusConflict)
	errTusAnswer       = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_ANSWER_INVALID, "the upload names one room, a member of it to open for, and a live object that waits for this account", http.StatusBadRequest)
	errTusInternal     = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_INTERNAL, "internal error", http.StatusInternalServerError)
	errTusMetadata     = tusRefusal(errorsv1.ErrorReason_ERROR_REASON_MEDIA_METADATA_TOO_LARGE, "Upload-Metadata is at most "+strconv.Itoa(maxMetadataHeader>>10)+" KiB", http.StatusRequestEntityTooLarge)
)

var gateKeys = []string{opensForKey, answersKey, answersOwnerKey}

var errTokenInvalid = errors.New("invalid upload token")

type UploadSettings struct {
	// ReadStall ends a PATCH whose client sends no bytes for this long; zero is the 60 s of tusd.
	ReadStall time.Duration
	// Pace is the least a body may arrive at; zero is defaultUploadPace.
	Pace platform.Pace
}

type uploadRoute struct {
	uploads *application.Uploads
	address platform.ClientAddress
	slots   uploadSlots
	pace    platform.Pace
	log     *slog.Logger
}

// uploadSlots caps the requests of the upload route that run at once: each may hold a lease wait, a database
// connection or buffered parts.
type uploadSlots struct {
	accounts, networks, total *platform.NetworkSlots
}

// UploadRoute mounts tusd at /media/uploads/ behind authentication. Only the creator of an unfinished
// upload may continue, inspect or terminate it.
func UploadRoute(
	guard *platform.RawGuard, address platform.ClientAddress, uploads *application.Uploads, composer *tus.StoreComposer,
	settings application.Settings, s UploadSettings, log *slog.Logger,
) (platform.Route, error) {
	u := uploadRoute{uploads: uploads, address: address, log: log, pace: cmp.Or(s.Pace, defaultUploadPace), slots: uploadSlots{
		accounts: platform.NewNetworkSlots(uploadsPerAccount),
		networks: platform.NewNetworkSlots(uploadsPerNetwork),
		total:    platform.NewNetworkSlots(uploadsInAll),
	}}
	h, err := tus.NewHandler(tus.Config{
		StoreComposer:                    composer,
		NetworkTimeout:                   s.ReadStall,
		GracefulRequestCompletionTimeout: finishAfterLeaving,
		BasePath:                         settings.Origin + uploadsPath,
		DisableDownload:                  true,
		DisableConcatenation:             true,
		Cors:                             &tus.CorsConfig{Disable: true},
		Logger:                           tusLogger(log),
		PreUploadCreateCallback:          u.preCreate,
		PreFinishResponseCallback:        u.preFinish,
		PreUploadTerminateCallback:       u.preTerminate,
	})
	if err != nil {
		return platform.Route{}, err //nolint:wrapcheck // a configuration error that startup shows as is
	}
	return platform.Route{
		Pattern: uploadsPath,
		Handler: guard.Authenticated(u.slotted(u.ownerOnly(http.StripPrefix(uploadsPath, h)))),
	}, nil
}

// tusLogger passes on only what tusd logs at error level: it logs every request in its own format.
func tusLogger(log *slog.Logger) *xslog.Logger {
	return xslog.New(xslog.NewTextHandler(errorLines{log}, &xslog.HandlerOptions{Level: xslog.LevelError}))
}

type errorLines struct{ log *slog.Logger }

func (w errorLines) Write(p []byte) (int, error) {
	level := slog.LevelWarn
	if bytes.Contains(p, []byte(" msg=InternalServerError ")) {
		level = slog.LevelError
	}
	w.log.Log(context.Background(), level, "media_tus_failed", "line", strings.TrimSpace(string(p)))
	return len(p), nil
}

// acquire takes a slot of the account, of its networks and of all, or none.
func (s uploadSlots) acquire(account string, networks []string) (release func(), ok bool) {
	var held []func()
	release = func() {
		for _, free := range held {
			free()
		}
	}
	for _, take := range []struct {
		slots *platform.NetworkSlots
		keys  []string
	}{{s.accounts, []string{account}}, {s.networks, networks}, {s.total, []string{""}}} {
		free, ok := take.slots.Acquire(take.keys)
		if !ok {
			release()
			return nil, false
		}
		held = append(held, free)
	}
	return release, true
}

func (u uploadRoute) slotted(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		principal, _ := platform.PrincipalFrom(r.Context())
		release, ok := u.slots.acquire(principal.Account, u.address.RequestNetworks(r))
		if !ok {
			refuseForNow(w, 10*time.Second)
			return
		}
		defer release()
		body := platform.NewPacedBody(w, r.Body, u.pace, errTusTooSlow)
		r.Body = body
		next.ServeHTTP(w, r)
		// What is left of the body would be read out before the answer leaves.
		if body.Cut() {
			_ = http.NewResponseController(w).SetReadDeadline(time.Now())
		}
	})
}

func refuseForNow(w http.ResponseWriter, wait time.Duration) {
	w.Header().Set("Retry-After", strconv.Itoa(int((wait+time.Second-1)/time.Second)))
	http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_RATE_LIMITED), http.StatusTooManyRequests)
}

// ownerOnly answers 404 for an upload of someone else, as for one that does not exist.
func (u uploadRoute) ownerOnly(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		name := strings.Trim(strings.TrimPrefix(r.URL.Path, uploadsPath), "/")
		if name == "" {
			u.create(w, r, next)
			return
		}
		principal, _ := platform.PrincipalFrom(r.Context())
		account, err := hex.DecodeString(principal.Account)
		if token, found := strings.CutPrefix(name, tokenPrefix); found {
			u.discardByToken(w, r, account, err, token)
			return
		}
		id, ok := mediaIDOf(name)
		if err != nil || !ok {
			http.NotFound(w, r)
			return
		}
		upload, err := u.uploads.Authorize(r.Context(), account, id)
		if errors.Is(err, application.ErrUploadNotFound) {
			http.NotFound(w, r)
			return
		}
		if err != nil {
			u.log.ErrorContext(r.Context(), "media_upload_authorize_failed", "error", err.Error())
			http.Error(w, "internal error", http.StatusInternalServerError)
			return
		}
		if upload.Finished() {
			if r.Method != http.MethodHead {
				http.NotFound(w, r)
				return
			}
			answerFinished(w, upload)
			return
		}
		// Every method: tusd takes X-HTTP-Method-Override, and a DELETE of a foreign multipart id asks the bucket too.
		if wait := u.uploads.TakeCall(account); wait > 0 {
			refuseForNow(w, wait)
			return
		}
		u.unfinished(w, r, next, upload)
	})
}

// unfinished hands a request about an unfinished upload to tusd and answers in its place what it cannot.
func (u uploadRoute) unfinished(w http.ResponseWriter, r *http.Request, next http.Handler, upload application.Upload) {
	held := &withheld{ResponseWriter: w, head: r.Method == http.MethodHead, full: strconv.FormatInt(upload.Declaration.Size, 10)}
	body := &readBody{ReadCloser: r.Body}
	r.Body = body
	next.ServeHTTP(held, r)
	if r.Method == http.MethodPatch && body.read.Load() {
		u.touchAfter(r, upload.ID)
	}
	switch held.status {
	case 0:
	case http.StatusNotFound:
		u.headAgain(w, r, upload)
	default:
		u.finishStranded(w, r, upload.ID, held.status)
	}
}

// answerFinished is the HEAD of a finished upload: tusd cannot answer it, its info object is gone.
func answerFinished(w http.ResponseWriter, upload application.Upload) {
	size := strconv.FormatInt(upload.Declaration.Size, 10)
	h := w.Header()
	h.Del("Content-Length")
	h.Del("Content-Type")
	h.Set("Tus-Resumable", "1.0.0")
	h.Set("Cache-Control", "no-store")
	h.Set("Upload-Offset", size)
	h.Set("Upload-Length", size)
	h.Set(mediaIDHeader, hex.EncodeToString(upload.ID))
	w.WriteHeader(http.StatusOK)
}

// withheld keeps back the answers tusd may not have the last word on: a 404 of a HEAD, and a success that names
// the full offset without a media id.
type withheld struct {
	http.ResponseWriter
	head bool
	full string
	// status is the one kept back, zero for none.
	status int
}

func (w *withheld) WriteHeader(code int) {
	notFound := w.head && code == http.StatusNotFound
	stranded := code < http.StatusMultipleChoices && w.Header().Get("Upload-Offset") == w.full && w.Header().Get(mediaIDHeader) == ""
	if notFound || stranded {
		w.status = code
		return
	}
	w.ResponseWriter.WriteHeader(code)
}

func (w *withheld) Write(p []byte) (int, error) {
	if w.status != 0 {
		return len(p), nil
	}
	return w.ResponseWriter.Write(p) //nolint:wrapcheck // the writer's own error
}

func (w *withheld) Unwrap() http.ResponseWriter { return w.ResponseWriter }

// headAgain asks again after a 404: a PATCH that held the lease may have finished the upload meanwhile.
func (u uploadRoute) headAgain(w http.ResponseWriter, r *http.Request, upload application.Upload) {
	upload, err := u.uploads.Authorize(r.Context(), upload.Owner, upload.ID)
	if err == nil && upload.Finished() {
		answerFinished(w, upload)
		return
	}
	w.WriteHeader(http.StatusNotFound)
}

// finishStranded answers for tusd, which holds every byte and would never finish: as a HEAD of a finished upload
// or a finishing PATCH does, 404 for the client to start over, 423 or 503 for it to ask later.
func (u uploadRoute) finishStranded(w http.ResponseWriter, r *http.Request, id []byte, status int) {
	h := w.Header()
	for _, name := range []string{"Upload-Offset", "Upload-Length", "Upload-Metadata", "Upload-Expires", "Content-Length"} {
		h.Del(name)
	}
	caller, err := callerOf(r.Context())
	if err != nil {
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_UNAUTHORIZED), http.StatusUnauthorized)
		return
	}
	upload, err := u.uploads.FinishStranded(r.Context(), caller, id)
	switch {
	case errors.Is(err, application.ErrUploadNotFound):
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_LOST), http.StatusNotFound)
	case errors.Is(err, application.ErrUploadBusy):
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_MEDIA_UPLOAD_LOCKED), http.StatusLocked)
	case errors.Is(err, platform.ErrSessionEnded):
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_UNAUTHORIZED), http.StatusUnauthorized)
	case err != nil:
		u.log.WarnContext(r.Context(), "media_upload_finish_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
		http.Error(w, platform.WireReason(errorsv1.ErrorReason_ERROR_REASON_MEDIA_INTERNAL), http.StatusServiceUnavailable)
	case status == http.StatusOK:
		answerFinished(w, upload)
	default:
		h.Set("Upload-Offset", strconv.FormatInt(upload.Declaration.Size, 10))
		h.Set(mediaIDHeader, hex.EncodeToString(id))
		w.WriteHeader(status)
	}
}

// discardByToken answers DELETE /media/uploads/~<hex token>: the upload the caller created with that token is
// dropped, and anything else is 404.
func (u uploadRoute) discardByToken(w http.ResponseWriter, r *http.Request, account []byte, accountErr error, token string) {
	raw, err := hex.DecodeString(token)
	if r.Method != http.MethodDelete || accountErr != nil || err != nil || len(raw) == 0 || len(raw) > maxTokenBytes {
		http.NotFound(w, r)
		return
	}
	err = u.uploads.DiscardByToken(r.Context(), account, raw)
	switch {
	case errors.Is(err, application.ErrUploadNotFound):
		http.NotFound(w, r)
	case err != nil:
		u.log.WarnContext(r.Context(), "media_upload_discard_failed", "error", err.Error())
		http.Error(w, "internal error", http.StatusInternalServerError)
	default:
		w.WriteHeader(http.StatusNoContent)
	}
}

type createdKey struct{}

// created is where preCreate leaves the id it reserved, for the request that asked for it.
type created struct{ id []byte }

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (s *statusRecorder) WriteHeader(code int) {
	s.status = code
	s.ResponseWriter.WriteHeader(code)
}

func (s *statusRecorder) Unwrap() http.ResponseWriter { return s.ResponseWriter }

// create drops a creation that tusd refused after preCreate, such as a creation-with-upload whose body is
// over the declared length or cut short: tusd made the multipart upload and its info object before reading the body.
func (u uploadRoute) create(w http.ResponseWriter, r *http.Request, next http.Handler) {
	holder := &created{}
	rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
	next.ServeHTTP(rec, r.WithContext(context.WithValue(r.Context(), createdKey{}, holder)))
	if holder.id == nil || rec.status < http.StatusBadRequest {
		return
	}
	ctx := context.WithoutCancel(r.Context())
	if err := u.uploads.Abandon(ctx, holder.id); err != nil {
		u.log.WarnContext(ctx, "media_upload_discard_failed", "media_id", hex.EncodeToString(holder.id), "error", err.Error())
	}
}

// readBody tells whether a request delivered bytes: tusd reads the body of a PATCH only after its offset matched.
type readBody struct {
	io.ReadCloser
	read atomic.Bool
}

func (b *readBody) Read(p []byte) (int, error) {
	n, err := b.ReadCloser.Read(p)
	if n > 0 {
		b.read.Store(true)
	}
	return n, err //nolint:wrapcheck // the reader's own error, io.EOF included
}

// touchAfter counts a PATCH that moved the offset as activity, so an upload that took long to send is not idle at once.
func (u uploadRoute) touchAfter(r *http.Request, id []byte) {
	ctx := context.WithoutCancel(r.Context())
	if err := u.uploads.Touch(ctx, id); err != nil {
		u.log.WarnContext(ctx, "media_upload_touch_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
	}
}

// mediaIDOf reads the object id out of a tus upload id, which is "<hex id>+<S3 multipart id>".
func mediaIDOf(tusID string) ([]byte, bool) {
	name, _, _ := strings.Cut(tusID, "+")
	id, err := hex.DecodeString(name)
	return id, err == nil && len(id) > 0
}

func (u uploadRoute) preCreate(hook tus.HookEvent) (tus.HTTPResponse, tus.FileInfoChanges, error) {
	caller, sessionErr := callerOf(hook.Context)
	if sessionErr != nil {
		return tus.HTTPResponse{}, tus.FileInfoChanges{}, errTusUnauthorized
	}
	if hook.Upload.SizeIsDeferred {
		return tus.HTTPResponse{}, tus.FileInfoChanges{}, errTusDeferred
	}
	if len(hook.HTTPRequest.Header.Get("Upload-Metadata")) > maxMetadataHeader {
		return tus.HTTPResponse{}, tus.FileInfoChanges{}, errTusMetadata
	}
	declared, err := parseMetadata(hook.Upload.MetaData)
	declared.Size = hook.Upload.Size
	token, tokenErr := parseToken(hook.Upload.MetaData)
	if err == nil {
		err = tokenErr
	}
	if err == nil {
		var id []byte
		id, err = u.uploads.Begin(hook.Context, caller, declared, token)
		if err == nil {
			if holder, ok := hook.Context.Value(createdKey{}).(*created); ok {
				holder.id = id
			}
			name := hex.EncodeToString(id)
			changes := tus.FileInfoChanges{ID: name, MetaData: knownMetadata(hook.Upload.MetaData)}
			header := tus.HTTPHeader{mediaIDHeader: name}
			if acted := givenKeys(hook.Upload.MetaData, gateKeys); len(acted) > 0 {
				header[actedOnHeader] = strings.Join(acted, ", ")
			}
			return tus.HTTPResponse{Header: header}, changes, nil
		}
	}
	return tus.HTTPResponse{}, tus.FileInfoChanges{}, u.createError(hook.Context, err)
}

func givenKeys(meta tus.MetaData, keys []string) []string {
	return slices.DeleteFunc(slices.Clone(keys), func(key string) bool {
		_, given := meta[key]
		return !given
	})
}

// knownMetadata is what tusd may store of a creation's metadata: the info object is not counted by any quota.
func knownMetadata(meta tus.MetaData) tus.MetaData {
	known := tus.MetaData{}
	for _, key := range []string{"kind", "rooms", "ttl", "token"} {
		if value, given := meta[key]; given {
			known[key] = value
		}
	}
	return known
}

// parseMetadata reads the Upload-Metadata of a creation request: kind (photo, clip or picture), rooms (room ids in
// base64url, comma separated), ttl (seconds, not for a picture) and the gateKeys (ids in hex).
func parseMetadata(meta tus.MetaData) (domain.Declaration, error) {
	kind, err := domain.ParseKind(meta["kind"])
	if err != nil {
		return domain.Declaration{}, err //nolint:wrapcheck // the domain error is the answer
	}
	rooms, err := parseRooms(meta["rooms"])
	if err != nil {
		return domain.Declaration{}, err
	}
	ttl, err := parseTTL(kind, meta)
	if err != nil {
		return domain.Declaration{}, err
	}
	gate, err := parseGate(meta)
	if err != nil {
		return domain.Declaration{}, err
	}
	return domain.Declaration{Kind: kind, Rooms: rooms, TTL: ttl, Gate: gate}, nil
}

func parseRooms(text string) ([][]byte, error) {
	if text == "" {
		return nil, nil
	}
	var rooms [][]byte
	for name := range strings.SplitSeq(text, ",") {
		room, err := base64.RawURLEncoding.DecodeString(strings.TrimRight(name, "="))
		if err != nil {
			return nil, domain.ErrRooms
		}
		rooms = append(rooms, room)
	}
	return rooms, nil
}

func parseTTL(kind domain.Kind, meta tus.MetaData) (time.Duration, error) {
	text, given := meta["ttl"]
	if kind == domain.KindPicture {
		if given {
			return 0, domain.ErrNoLifetime
		}
		return 0, nil
	}
	seconds, err := strconv.ParseInt(text, 10, 64)
	if err != nil || seconds <= 0 || seconds > int64(domain.MaxTTL/time.Second) {
		return 0, domain.ErrTTL
	}
	return time.Duration(seconds) * time.Second, nil
}

func parseGate(meta tus.MetaData) (domain.Gate, error) {
	ids := map[string][]byte{}
	for _, key := range givenKeys(meta, gateKeys) {
		id, err := hex.DecodeString(meta[key])
		if err != nil || len(id) == 0 {
			return domain.Gate{}, domain.ErrGate
		}
		ids[key] = id
	}
	return domain.Gate{OpensFor: ids[opensForKey], Answers: ids[answersKey], AnswersOwner: ids[answersOwnerKey]}, nil
}

// parseToken reads the optional token of a creation request, the client's handle on an upload it may lose.
func parseToken(meta tus.MetaData) ([]byte, error) {
	text, given := meta["token"]
	if !given {
		return nil, nil
	}
	token, err := hex.DecodeString(text)
	if err != nil || len(token) == 0 || len(token) > maxTokenBytes {
		return nil, errTokenInvalid
	}
	return token, nil
}

var createRefusals = []struct {
	cause  error
	answer tus.Error
}{
	{domain.ErrKind, errTusKind},
	{domain.ErrNoLifetime, errTusNoTTL},
	{domain.ErrPictureRooms, errTusPictureRooms},
	{domain.ErrPictureTooLarge, errTusPictureLarge},
	{domain.ErrPictureQuota, errTusPictureQuota},
	{domain.ErrRooms, errTusRooms},
	{domain.ErrTTL, errTusTTL},
	{domain.ErrEmpty, errTusEmpty},
	{domain.ErrTooLarge, errTusTooLarge},
	{domain.ErrQuota, errTusQuota},
	{domain.ErrServerQuota, errTusServerQuota},
	{domain.ErrUploadLimit, errTusUploadQuota},
	{domain.ErrUploadRate, errTusUploadRate},
	{domain.ErrGate, errTusAnswer},
	{errTokenInvalid, errTusToken},
	{application.ErrTokenInUse, errTusTokenInUse},
	{application.ErrNotMember, errTusNotMember},
}

func (u uploadRoute) createError(ctx context.Context, err error) error {
	var unlinked platform.UnlinkedError
	switch {
	case errors.Is(err, platform.ErrSessionEnded):
		return errTusUnauthorized
	case errors.As(err, &unlinked):
		return tusRefusal(errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_UNLINKED, "join a room with another account to unlock this, limit "+unlinked.Limit, http.StatusForbidden)
	}
	for _, refusal := range createRefusals {
		if errors.Is(err, refusal.cause) {
			return refusal.answer
		}
	}
	u.log.ErrorContext(ctx, "media_upload_create_failed", "error", err.Error())
	return errTusInternal
}

func (u uploadRoute) preFinish(hook tus.HookEvent) (tus.HTTPResponse, error) {
	id, ok := mediaIDOf(hook.Upload.ID)
	if !ok {
		u.log.WarnContext(hook.Context, "media_upload_id_invalid", "upload_id", hook.Upload.ID)
		return tus.HTTPResponse{}, errTusInternal
	}
	caller, sessionErr := callerOf(hook.Context)
	if sessionErr != nil {
		return tus.HTTPResponse{}, errTusUnauthorized
	}
	err := u.uploads.Finish(hook.Context, caller, id)
	if errors.Is(err, platform.ErrSessionEnded) {
		return tus.HTTPResponse{}, errTusUnauthorized
	}
	if err != nil {
		u.log.ErrorContext(hook.Context, "media_upload_finish_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
		return tus.HTTPResponse{}, errTusInternal
	}
	return tus.HTTPResponse{Header: tus.HTTPHeader{mediaIDHeader: hex.EncodeToString(id)}}, nil
}

func (u uploadRoute) preTerminate(hook tus.HookEvent) (tus.HTTPResponse, error) {
	id, ok := mediaIDOf(hook.Upload.ID)
	if !ok {
		return tus.HTTPResponse{}, tus.ErrNotFound
	}
	caller, sessionErr := callerOf(hook.Context)
	if sessionErr != nil {
		return tus.HTTPResponse{}, errTusUnauthorized
	}
	if err := u.uploads.Terminate(hook.Context, caller.Account, id, hook.Upload.Offset); err != nil {
		u.log.ErrorContext(hook.Context, "media_upload_cancel_failed", "media_id", hex.EncodeToString(id), "error", err.Error())
		return tus.HTTPResponse{}, errTusInternal
	}
	return tus.HTTPResponse{}, nil
}
