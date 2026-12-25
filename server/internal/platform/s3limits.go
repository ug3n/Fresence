package platform

import (
	"cmp"
	"context"
	"errors"
	"io"
	"net/http"
	"sync/atomic"
	"time"

	awsmiddleware "github.com/aws/aws-sdk-go-v2/aws/middleware"
	"github.com/aws/aws-sdk-go-v2/aws/retry"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/smithy-go/middleware"
	smithyhttp "github.com/aws/smithy-go/transport/http"
)

// S3Limits are the times a bucket call may take; a zero field is the production time.
type S3Limits struct {
	// Call is one try of a request without object bytes, up to the answer's headers.
	Call time.Duration
	// Transfer is one try of a request that sends object bytes.
	Transfer time.Duration
	// Complete is one try of the completion of a multipart upload.
	Complete time.Duration
	// Silence is how long a read of an answer's body may bring no byte.
	Silence time.Duration
}

const (
	bucketCall     = 15 * time.Second
	bucketTransfer = time.Minute
	// Cloudflare R2 may take longer to join the parts than to answer other calls.
	bucketComplete = time.Minute
	bucketSilence  = 30 * time.Second
	bucketTries    = 2
	// smallRequest is above any info object or list of keys and below any part worth a long try.
	smallRequest = 64 << 10
)

func (l S3Limits) orDefaults() S3Limits {
	return S3Limits{
		Call:     cmp.Or(l.Call, bucketCall),
		Transfer: cmp.Or(l.Transfer, bucketTransfer),
		Complete: cmp.Or(l.Complete, bucketComplete),
		Silence:  cmp.Or(l.Silence, bucketSilence),
	}
}

func bucketRetryer() *retry.Standard {
	return retry.NewStandard(func(o *retry.StandardOptions) {
		o.MaxAttempts = bucketTries
		o.MaxBackoff = time.Second
	})
}

// bucketSilent ends a try the bucket did not answer in time. It does not wrap the cancellation of the
// try, which the SDK would never retry.
type bucketSilent struct{ limit time.Duration }

func (e bucketSilent) Error() string { return "bucket silent for " + e.limit.String() }

// RetryableError is read by the retryer of the SDK.
func (bucketSilent) RetryableError() bool { return true }

// limitTries gives every try of every bucket call an end that does not depend on the caller's context.
func (l S3Limits) limitTries(stack *middleware.Stack) error {
	//nolint:wrapcheck // NewS3 builds the client, the SDK reports this on the first call
	return stack.Finalize.Insert(middleware.FinalizeMiddlewareFunc("FresenceTryLimit", l.try), (*retry.Attempt)(nil).ID(), middleware.After)
}

func (l S3Limits) try(
	ctx context.Context, in middleware.FinalizeInput, next middleware.FinalizeHandler,
) (middleware.FinalizeOutput, middleware.Metadata, error) {
	limit := l.Call
	switch {
	case awsmiddleware.GetOperationName(ctx) == "CompleteMultipartUpload":
		limit = l.Complete
	case sendsObjectBytes(in.Request):
		limit = l.Transfer
	}
	ctx, cancel := context.WithCancelCause(ctx)
	deadline := time.AfterFunc(limit, func() { cancel(bucketSilent{limit}) })
	out, metadata, err := next.HandleFinalize(ctx, in)
	deadline.Stop()
	if silent, ok := silence(ctx); err != nil && ok {
		err = silent
	}
	// The body of a downloaded object is read after the call returns, so the try lives until it is closed.
	if object, ok := out.Result.(*s3.GetObjectOutput); ok && err == nil {
		object.Body = newSilenceBody(ctx, cancel, object.Body, l.Silence)
		return out, metadata, nil
	}
	cancel(nil)
	return out, metadata, err //nolint:wrapcheck // the SDK reads its own errors
}

func sendsObjectBytes(request any) bool {
	r, ok := request.(*smithyhttp.Request)
	if !ok {
		return false
	}
	size, known, err := r.StreamLength()
	return err != nil || !known || size > smallRequest
}

// silence tells whether the try of ctx ran out of time, and marks the request that asked for it.
func silence(ctx context.Context) (bucketSilent, bool) {
	var silent bucketSilent
	if !errors.As(context.Cause(ctx), &silent) {
		return silent, false
	}
	if mark, ok := ctx.Value(silenceKey{}).(*atomic.Bool); ok {
		mark.Store(true)
	}
	return silent, true
}

// silenceBody ends a body that brings no byte for limit. Only the time inside Read counts, so a reader
// that pauses is not cut.
type silenceBody struct {
	io.ReadCloser
	ctx    context.Context //nolint:containedctx // the context of the try, which the body outlives
	cancel context.CancelCauseFunc
	timer  *time.Timer
	limit  time.Duration
}

func newSilenceBody(ctx context.Context, cancel context.CancelCauseFunc, body io.ReadCloser, limit time.Duration) *silenceBody {
	timer := time.AfterFunc(limit, func() { cancel(bucketSilent{limit}) })
	timer.Stop()
	return &silenceBody{ReadCloser: body, ctx: ctx, cancel: cancel, timer: timer, limit: limit}
}

func (b *silenceBody) Read(p []byte) (int, error) {
	b.timer.Reset(b.limit)
	n, err := b.ReadCloser.Read(p)
	b.timer.Stop()
	if silent, ok := silence(b.ctx); err != nil && ok {
		return n, silent
	}
	return n, err //nolint:wrapcheck // io.EOF has to stay itself
}

func (b *silenceBody) Close() error {
	b.timer.Stop()
	err := b.ReadCloser.Close()
	b.cancel(nil)
	return err //nolint:wrapcheck // the body's own error
}

type silenceKey struct{}

// answerSilence makes a raw request that failed on a silent bucket answer 503, which a client tries
// again, where its handler would answer 500.
func answerSilence(w http.ResponseWriter, r *http.Request) (http.ResponseWriter, *http.Request) {
	mark := new(atomic.Bool)
	return &silenceWriter{ResponseWriter: w, mark: mark}, r.WithContext(context.WithValue(r.Context(), silenceKey{}, mark))
}

type silenceWriter struct {
	http.ResponseWriter
	mark *atomic.Bool
}

func (w *silenceWriter) WriteHeader(code int) {
	if code == http.StatusInternalServerError && w.mark.Load() {
		code = http.StatusServiceUnavailable
	}
	w.ResponseWriter.WriteHeader(code)
}

func (w *silenceWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }
