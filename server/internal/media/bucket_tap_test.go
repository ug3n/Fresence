package media_test

import (
	"io"
	"maps"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"testing"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// bucketTap counts what the server asks of the bucket and fails the calls a test names.
type bucketTap struct {
	mu    sync.Mutex
	calls map[string]int
	// fault answers a call in the bucket's place when it reports true.
	fault func(http.ResponseWriter, *http.Request) bool
	sent  atomic.Int64
	read  atomic.Int64
	// bucket passes a call on to the bucket.
	bucket http.Handler
}

type countedBody struct {
	io.ReadCloser
	n *atomic.Int64
}

func (b countedBody) Read(p []byte) (int, error) {
	n, err := b.ReadCloser.Read(p)
	b.n.Add(int64(n))
	return n, err
}

func bucketCall(r *http.Request) string {
	q := r.URL.Query()
	switch {
	case q.Has("uploads") && r.Method == http.MethodPost:
		return "CreateMultipartUpload"
	case q.Has("uploads"):
		return "ListMultipartUploads"
	case q.Has("delete"):
		return "DeleteObjects"
	case q.Has("uploadId"):
		return map[string]string{
			http.MethodPut: "UploadPart", http.MethodGet: "ListParts",
			http.MethodPost: "CompleteMultipartUpload", http.MethodDelete: "AbortMultipartUpload",
		}[r.Method]
	}
	name := map[string]string{
		http.MethodPut: "PutObject", http.MethodGet: "GetObject", http.MethodHead: "HeadObject", http.MethodDelete: "DeleteObject",
	}[r.Method]
	if _, suffix, found := strings.Cut(r.URL.Path, "/uploads/"); found {
		_, kind, _ := strings.Cut(suffix, ".")
		name += " " + kind
	}
	return name
}

func (b *bucketTap) reset() {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.calls = map[string]int{}
	b.sent.Store(0)
	b.read.Store(0)
}

// refuse answers the named call with 503, as an overloaded bucket does; part narrows it to one part number.
func (b *bucketTap) refuse(name, part string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.fault = func(w http.ResponseWriter, r *http.Request) bool {
		if bucketCall(r) != name || part != "" && r.URL.Query().Get("partNumber") != part {
			return false
		}
		w.WriteHeader(http.StatusServiceUnavailable)
		return true
	}
}

// loseAnswers lets the bucket do the named call and drops the connection instead of answering, the first n times.
func (b *bucketTap) loseAnswers(name string, n int) {
	b.afterCall(name, func(http.ResponseWriter, *httptest.ResponseRecorder) {
		if n > 0 {
			n--
			panic(http.ErrAbortHandler)
		}
	})
}

// afterCall lets the bucket do the named call and runs then before its answer is passed on.
func (b *bucketTap) afterCall(name string, then func(http.ResponseWriter, *httptest.ResponseRecorder)) {
	b.mu.Lock()
	defer b.mu.Unlock()
	var one sync.Mutex
	b.fault = func(w http.ResponseWriter, r *http.Request) bool {
		if bucketCall(r) != name {
			return false
		}
		done := httptest.NewRecorder()
		b.bucket.ServeHTTP(done, r)
		one.Lock()
		defer one.Unlock()
		then(w, done)
		maps.Copy(w.Header(), done.Header())
		w.WriteHeader(done.Code)
		_, _ = w.Write(done.Body.Bytes())
		return true
	}
}

func (b *bucketTap) heal() {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.fault = nil
}

func (b *bucketTap) all() map[string]int {
	b.mu.Lock()
	defer b.mu.Unlock()
	return maps.Clone(b.calls)
}

func worldBehindBucketTap(t *testing.T, tune ...func(*platform.Config)) (*world, *bucketTap) {
	t.Helper()
	tap := &bucketTap{calls: map[string]int{}}
	var front *httptest.Server
	behindTap := func(c *platform.Config) {
		if front == nil {
			target, err := url.Parse(c.S3.Endpoint)
			if err != nil {
				t.Fatal(err)
			}
			proxy := &httputil.ReverseProxy{Rewrite: func(r *httputil.ProxyRequest) {
				r.Out.URL.Scheme, r.Out.URL.Host, r.Out.Host = target.Scheme, target.Host, r.In.Host
			}, ModifyResponse: func(res *http.Response) error {
				res.Body = countedBody{res.Body, &tap.read}
				return nil
			}}
			tap.bucket = proxy
			front = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				call := bucketCall(r)
				tap.mu.Lock()
				tap.calls[call]++
				fault := tap.fault
				tap.mu.Unlock()
				if fault != nil && fault(w, r) {
					return
				}
				r.Body = countedBody{r.Body, &tap.sent}
				proxy.ServeHTTP(w, r)
			}))
			t.Cleanup(front.Close)
		}
		c.S3.Endpoint = front.URL
	}
	return newWorld(t, append([]func(*platform.Config){behindTap}, tune...)...), tap
}
