package platform_test

import (
	"context"
	"io"
	"net/http"
	"strconv"
	"testing"
	"testing/synctest"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/service/s3"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// drippingBucket answers at once and then brings one byte of the object after each pause.
type drippingBucket struct {
	bytes int
	pause time.Duration
}

func (b drippingBucket) Do(r *http.Request) (*http.Response, error) {
	return &http.Response{
		StatusCode: http.StatusOK,
		Header:     http.Header{"Content-Length": {strconv.Itoa(b.bytes)}},
		Body:       &drippingBody{gone: r.Context(), left: b.bytes, pause: b.pause},
		Request:    r,
	}, nil
}

type drippingBody struct {
	gone  context.Context //nolint:containedctx // a body of net/http ends with the context of its request
	left  int
	pause time.Duration
}

func (b *drippingBody) Read(p []byte) (int, error) {
	if b.left == 0 {
		return 0, io.EOF
	}
	select {
	case <-time.After(b.pause):
	case <-b.gone.Done():
		return 0, b.gone.Err()
	}
	b.left--
	p[0] = 0
	return 1, nil
}

func (*drippingBody) Close() error { return nil }

// The clock of a synctest bubble moves only when every goroutine waits, so a busy machine cannot stretch a pause.
func TestADownloadThatMakesProgressIsNotCut(t *testing.T) {
	t.Parallel()
	const size = 9
	limits := platform.S3Limits{Call: 15 * time.Second, Silence: 30 * time.Second}
	for name, c := range map[string]struct {
		pause time.Duration
		cut   bool
	}{
		"pauses under the silence limit": {pause: limits.Silence - time.Second},
		"a pause over the silence limit": {pause: limits.Silence + time.Second, cut: true},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			synctest.Test(t, func(t *testing.T) {
				store, err := platform.NewS3(platform.Config{S3: platform.S3Config{
					Endpoint: "http://bucket.invalid", Bucket: "media", AccessKey: "key", SecretKey: "secret",
					PathStyle: true, Limits: limits,
				}})
				if err != nil {
					t.Fatal(err)
				}
				object, err := store.Client.GetObject(t.Context(),
					&s3.GetObjectInput{Bucket: aws.String(store.Bucket), Key: aws.String("photo")},
					func(o *s3.Options) { o.HTTPClient = drippingBucket{bytes: size, pause: c.pause} })
				if err != nil {
					t.Fatal(err)
				}
				defer object.Body.Close()
				first, err := io.CopyN(io.Discard, object.Body, 1)
				if c.cut {
					if err == nil {
						t.Fatal("a silent bucket did not cut the body")
					}
					return
				}
				if err != nil {
					t.Fatal(err)
				}
				// A reader that pauses is not a silent bucket.
				time.Sleep(2 * limits.Silence)
				rest, err := io.Copy(io.Discard, object.Body)
				if got := first + rest; err != nil || got != size {
					t.Errorf("got %d bytes of %d: %v", got, size, err)
				}
			})
		})
	}
}
