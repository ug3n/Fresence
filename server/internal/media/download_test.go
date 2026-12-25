package media_test

import (
	"io"
	"maps"
	"net"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"strconv"
	"sync"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type bucketCalls struct {
	mu sync.Mutex
	n  map[string]int
}

func (b *bucketCalls) take() map[string]int {
	b.mu.Lock()
	defer b.mu.Unlock()
	out := maps.Clone(b.n)
	clear(b.n)
	return out
}

func worldCountingBucketCalls(t *testing.T) (*world, *bucketCalls) {
	t.Helper()
	calls := &bucketCalls{n: map[string]int{}}
	w := newWorld(t, func(c *platform.Config) {
		target, err := url.Parse(c.S3.Endpoint)
		if err != nil {
			t.Fatal(err)
		}
		forward := httputil.NewSingleHostReverseProxy(target)
		srv := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
			calls.mu.Lock()
			calls.n[r.Method]++
			calls.mu.Unlock()
			forward.ServeHTTP(rw, r)
		}))
		t.Cleanup(srv.Close)
		c.S3.Endpoint = srv.URL
	})
	return w, calls
}

func (w *world) signedPath(p *person, id []byte) string {
	w.t.Helper()
	got, err := w.getMedia(w.first, p, id)
	if err != nil {
		w.t.Fatal(err)
	}
	u, err := url.Parse(got.GetUrl())
	if err != nil {
		w.t.Fatal(err)
	}
	return u.RequestURI()
}

// stalledDownload asks for path, reads the head of the answer and no more.
func (w *world) stalledDownload(path string) net.Conn {
	w.t.Helper()
	u, err := url.Parse(w.first.app.URL)
	if err != nil {
		w.t.Fatal(err)
	}
	conn, err := new(net.Dialer).DialContext(w.t.Context(), "tcp", u.Host)
	if err != nil {
		w.t.Fatal(err)
	}
	w.t.Cleanup(func() { _ = conn.Close() })
	if _, err := conn.Write([]byte("GET " + path + " HTTP/1.1\r\nHost: " + u.Host + "\r\n\r\n")); err != nil {
		w.t.Fatal(err)
	}
	status := make([]byte, len("HTTP/1.1 200"))
	if _, err := io.ReadFull(conn, status); err != nil || string(status) != "HTTP/1.1 200" {
		w.t.Fatalf("download: %q %v", status, err)
	}
	return conn
}

// largerThanSocketBuffers keeps a download whose client reads nothing from ever being written out.
const largerThanSocketBuffers = 8 << 20

func TestASignedURLStreamsToAnyNumberOfClientsAtOnce(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	path := w.signedPath(alice, w.upload(alice, photoTo(day, w.newRoom(alice)), payload(largerThanSocketBuffers, 1)))
	conns := make([]net.Conn, 0, 32)
	for range 32 {
		conns = append(conns, w.stalledDownload(path))
	}

	res := w.do(w.first, http.MethodGet, path, "", nil, nil)

	if res.status != http.StatusTooManyRequests || res.header.Get("Retry-After") == "" {
		t.Fatalf("a 33rd download of one network: %d with Retry-After %q, want 429 with a delay", res.status, res.header.Get("Retry-After"))
	}
	_ = conns[0].Close()
	platformtest.Eventually(t, "a slot frees when a client leaves", func() bool {
		return w.do(w.first, http.MethodHead, path, "", nil, nil).status == http.StatusOK
	})
}

func TestADownloadWhoseClientStopsReadingIsDropped(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{WriteStall: 300 * time.Millisecond})
	alice := w.register("alice")
	path := w.signedPath(alice, w.upload(alice, photoTo(day, w.newRoom(alice)), payload(largerThanSocketBuffers, 1)))

	w.stalledDownload(path)

	platformtest.Eventually(t, "the stalled download is dropped", func() bool {
		return len(w.first.app.Logs.Lines("media_download_interrupted")) == 1
	})
}

func TestAHeadOfASignedURLReadsTheObjectFromTheBucket(t *testing.T) {
	t.Parallel()
	w, calls := worldCountingBucketCalls(t)
	alice := w.register("alice")
	data := payload(1000, 1)
	path := w.signedPath(alice, w.upload(alice, photoTo(day, w.newRoom(alice)), data))
	calls.take()

	for range 20 {
		res := w.do(w.first, http.MethodHead, path, "", nil, nil)
		if res.status != http.StatusOK || res.header.Get("Content-Length") != strconv.Itoa(len(data)) {
			t.Fatalf("HEAD: %d with Content-Length %q", res.status, res.header.Get("Content-Length"))
		}
	}

	if made := calls.take(); len(made) != 0 {
		t.Fatalf("bucket calls: %v", made)
	}
}
