package media_test

import (
	"bytes"
	"errors"
	"io"
	"net/http"
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

var errClientGone = errors.New("client went away")

type cutReader struct {
	r io.Reader
}

func (c cutReader) Read(b []byte) (int, error) {
	n, err := c.r.Read(b)
	if errors.Is(err, io.EOF) {
		return n, errClientGone
	}
	return n, err
}

func (w *world) leftovers() (multipart int, keys []string) {
	w.t.Helper()
	return len(w.multipartUploads()), append(platformtest.Keys(w.t, w.bucket, "uploads/"), w.objectKeys()...)
}

func TestFailedCreationWithUploadLeavesNothingInTheBucket(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	d := photoTo(time.Hour, a)

	overlong := w.do(w.first, http.MethodPost, "/media/uploads/", alice.token, withHeaders(map[string]string{
		"Upload-Length": "16", "Upload-Metadata": d.header(), "Content-Type": "application/offset+octet-stream",
	}), bytes.NewReader(make([]byte, 24)))
	if overlong.status != http.StatusRequestEntityTooLarge {
		t.Fatalf("24 bytes into a creation of 16: %d %s, want 413", overlong.status, overlong.body)
	}
	platformtest.Eventually(t, "a refused creation-with-upload leaves nothing in the bucket", func() bool {
		n, keys := w.leftovers()
		return n == 0 && len(keys) == 0
	})

	const size = 12 * mib
	req, err := http.NewRequestWithContext(t.Context(), http.MethodPost, w.first.app.URL+"/media/uploads/",
		cutReader{bytes.NewReader(payload(11*mib, 3))})
	if err != nil {
		t.Fatal(err)
	}
	req.ContentLength = size
	req.Header.Set("Authorization", "Bearer "+alice.token)
	for k, v := range withHeaders(map[string]string{
		"Upload-Length": strconv.Itoa(size), "Upload-Metadata": d.header(), "Content-Type": "application/offset+octet-stream",
	}) {
		req.Header.Set(k, v)
	}
	if res, err := http.DefaultClient.Do(req); err == nil {
		_ = res.Body.Close()
	}
	platformtest.Eventually(t, "a creation-with-upload cut after 11 MiB leaves nothing in the bucket", func() bool {
		n, keys := w.leftovers()
		return n == 0 && len(keys) == 0
	})
	if res := w.tusCreate(w.first, alice.token, size, d); res.status != http.StatusCreated {
		t.Fatalf("a create after the failed ones: %d %s", res.status, res.body)
	}
}
