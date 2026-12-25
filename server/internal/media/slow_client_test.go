package media_test

import (
	"context"
	"net/http"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestAClientThatStopsWaitingKeepsTheBytesConfirmedBefore(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindFakeBucket(t, func(c *platform.Config) { c.S3.Limits = platform.S3Limits{} })
	alice := w.register("alice")
	path := w.openUpload(alice)
	// Past the 10 s tusd gives a request whose client left, under the limit of one try of the bucket.
	bucket.holdPart.Store(int64(12 * time.Second))
	ctx, leave := context.WithCancel(t.Context())
	defer leave()
	go func() {
		<-bucket.partHeld
		leave()
	}()
	before := w.finished()
	w.outcome(ctx, http.MethodPatch, path, alice.token, patchHeader(mib), payload(mib, 63))
	for w.finished() == before && t.Context().Err() == nil {
		time.Sleep(50 * time.Millisecond)
	}
	bucket.holdPart.Store(0)
	if head := w.tusHead(w.first, alice.token, path); head.offset != 2*mib {
		t.Fatalf("HEAD %d, offset %d, want %d", head.status, head.offset, 2*mib)
	}
}
