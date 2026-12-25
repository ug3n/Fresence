package media_test

import (
	"bytes"
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/netip"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

var shortLimits = platform.S3Limits{
	Call:     2 * time.Second,
	Transfer: 5 * time.Second,
	Complete: 5 * time.Second,
	Silence:  2 * time.Second,
}

// allowedHeld covers two tries of a call and the second the retry may wait between them, on a loaded machine.
const allowedHeld = 10 * time.Second

// fakeBucket stands in front of the real one. A call that arrives while it is silent never gets an answer, not even
// after the bucket is back, as when a load balancer lost the backend of an open connection.
type fakeBucket struct {
	silent      atomic.Bool
	headersOnly atomic.Bool
	drip        atomic.Int64
	// holdPart delays the write of an incomplete part, which partHeld announces.
	holdPart atomic.Int64
	partHeld chan struct{}
}

func (b *fakeBucket) hold(r *http.Request) {
	pause := time.Duration(b.holdPart.Load())
	if pause == 0 || r.Method != http.MethodPut || !strings.HasSuffix(r.URL.Path, ".part") {
		return
	}
	// The server notices that the caller gave up only once the body is read.
	body, err := io.ReadAll(r.Body)
	if err != nil {
		panic(http.ErrAbortHandler)
	}
	r.Body = io.NopCloser(bytes.NewReader(body))
	b.partHeld <- struct{}{}
	select {
	case <-time.After(pause):
	case <-r.Context().Done():
		panic(http.ErrAbortHandler)
	}
}

func worldBehindFakeBucket(t *testing.T, tune ...func(*platform.Config)) (*world, *fakeBucket) {
	t.Helper()
	bucket, over := &fakeBucket{partHeld: make(chan struct{}, 1)}, make(chan struct{})
	var front *httptest.Server
	w := newWorld(t, func(c *platform.Config) {
		if front == nil {
			target, err := url.Parse(c.S3.Endpoint)
			if err != nil {
				t.Fatal(err)
			}
			proxy := &httputil.ReverseProxy{
				FlushInterval: -1,
				Rewrite: func(r *httputil.ProxyRequest) {
					r.Out.URL.Scheme, r.Out.URL.Host, r.Out.Host = target.Scheme, target.Host, r.In.Host
				},
				ModifyResponse: func(res *http.Response) error {
					res.Body = &fakeBody{ReadCloser: res.Body, bucket: bucket, over: over, gone: res.Request.Context().Done()}
					return nil
				},
				ErrorHandler: func(http.ResponseWriter, *http.Request, error) { panic(http.ErrAbortHandler) },
			}
			front = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if !bucket.silent.Load() {
					bucket.hold(r)
					proxy.ServeHTTP(w, r)
					return
				}
				select {
				case <-over:
				case <-r.Context().Done():
				}
				panic(http.ErrAbortHandler)
			}))
		}
		c.S3.Endpoint = front.URL
		c.S3.Limits = shortLimits
		c.TrustedProxies = append(c.TrustedProxies, netip.MustParsePrefix("127.0.0.0/8"))
		for _, f := range tune {
			f(c)
		}
	})
	t.Cleanup(func() { close(over) })
	return w, bucket
}

type fakeBody struct {
	io.ReadCloser
	bucket *fakeBucket
	over   chan struct{}
	gone   <-chan struct{}
	sent   int
	next   int
}

func (b *fakeBody) Read(p []byte) (int, error) {
	if b.bucket.headersOnly.Load() {
		select {
		case <-b.over:
		case <-b.gone:
		}
		return 0, io.ErrUnexpectedEOF
	}
	// One pause before each further MiB of a dripping body.
	if pause := time.Duration(b.bucket.drip.Load()); pause > 0 && b.sent >= b.next {
		b.next += mib
		select {
		case <-time.After(pause):
		case <-b.over:
		case <-b.gone:
		}
	}
	n, err := b.ReadCloser.Read(p)
	b.sent += n
	return n, err
}

func (w *world) raw(ctx context.Context, method, target, token string, header map[string]string, body []byte) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, method, w.first.app.URL+target, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	for k, v := range header {
		req.Header.Set(k, v)
	}
	return http.DefaultClient.Do(req)
}

// outcome is the status of the answer, followed by "cut" when the body ended short of it.
func (w *world) outcome(ctx context.Context, method, target, token string, header map[string]string, body []byte) string {
	res, err := w.raw(ctx, method, target, token, header, body)
	if err != nil {
		return "no answer"
	}
	defer res.Body.Close()
	if _, err := io.Copy(io.Discard, res.Body); err != nil {
		return strconv.Itoa(res.StatusCode) + " cut"
	}
	return strconv.Itoa(res.StatusCode)
}

func patchHeader(offset int64) map[string]string {
	return withHeaders(map[string]string{
		"Upload-Offset": strconv.FormatInt(offset, 10), "Content-Type": "application/offset+octet-stream",
	})
}

func (w *world) signedTarget(alice *person, size int) string {
	w.t.Helper()
	id := w.upload(alice, photoTo(day, w.newRoom(alice)), payload(size, 62))
	res, err := w.getMedia(w.first, alice, id)
	if err != nil {
		w.t.Fatal(err)
	}
	u, err := url.Parse(res.GetUrl())
	if err != nil {
		w.t.Fatal(err)
	}
	return u.RequestURI()
}

func (w *world) openUpload(alice *person) string {
	w.t.Helper()
	path := locationPath(w.t, w.tusCreate(w.first, alice.token, 6*mib, photoTo(day, w.newRoom(alice))))
	if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(payload(mib, 61))); res.status != http.StatusNoContent {
		w.t.Fatalf("first chunk: %d", res.status)
	}
	return path
}

func (w *world) finished() float64 {
	w.t.Helper()
	families, err := w.registry.Gather()
	if err != nil {
		w.t.Fatal(err)
	}
	var sum float64
	for _, f := range families {
		if f.GetName() != "fresence_http_request_duration_seconds" {
			continue
		}
		for _, m := range f.GetMetric() {
			sum += float64(m.GetHistogram().GetSampleCount())
		}
	}
	return sum
}

func TestAHungBucketLetsGoOfEachCall(t *testing.T) {
	t.Parallel()
	type call struct {
		prepare func(w *world, alice *person) func(ctx context.Context) string
		want    string
	}
	calls := map[string]call{
		"HEAD": {want: "503", prepare: func(w *world, alice *person) func(context.Context) string {
			path := w.openUpload(alice)
			return func(ctx context.Context) string {
				return w.outcome(ctx, http.MethodHead, path, alice.token, tusHeaders, nil)
			}
		}},
		"PATCH": {want: "503", prepare: func(w *world, alice *person) func(context.Context) string {
			path := w.openUpload(alice)
			return func(ctx context.Context) string {
				return w.outcome(ctx, http.MethodPatch, path, alice.token, patchHeader(mib), payload(mib, 63))
			}
		}},
		"POST": {want: "503", prepare: func(w *world, alice *person) func(context.Context) string {
			header := withHeaders(map[string]string{"Upload-Length": "1000", "Upload-Metadata": photoTo(day, w.newRoom(alice)).header()})
			return func(ctx context.Context) string {
				return w.outcome(ctx, http.MethodPost, "/media/uploads/", alice.token, header, nil)
			}
		}},
		"GET": {want: "503", prepare: func(w *world, alice *person) func(context.Context) string {
			target := w.signedTarget(alice, 1000)
			return func(ctx context.Context) string { return w.outcome(ctx, http.MethodGet, target, "", nil, nil) }
		}},
	}
	for name, c := range calls {
		for client, patience := range map[string]time.Duration{"client stays": 3 * allowedHeld, "client leaves": time.Second} {
			t.Run(name+", "+client, func(t *testing.T) {
				t.Parallel()
				w, bucket := worldBehindFakeBucket(t)
				alice := w.register("alice")
				run := c.prepare(w, alice)
				bucket.silent.Store(true)

				before, started := w.finished(), time.Now()
				ctx, leave := context.WithTimeout(t.Context(), patience)
				defer leave()
				answer := make(chan string, 1)
				go func() { answer <- run(ctx) }()
				for w.finished() == before && time.Since(started) < 2*allowedHeld {
					time.Sleep(20 * time.Millisecond)
				}
				if held := time.Since(started); held > allowedHeld {
					t.Errorf("the server still works on the call after %s", held)
				}
				want := c.want
				if client == "client leaves" {
					want = "no answer"
				}
				if got := <-answer; got != want {
					t.Errorf("answer %q, want %q", got, want)
				}
			})
		}
	}
}

func TestADownloadFromASilentBucketEnds(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct {
		want   string
		silent func(bucket *fakeBucket)
	}{
		"headers and no byte": {want: "503", silent: func(b *fakeBucket) { b.headersOnly.Store(true) }},
		"stops in the middle": {want: "cut"},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w, bucket := worldBehindFakeBucket(t)
			alice := w.register("alice")
			target := w.signedTarget(alice, 9*mib)
			if c.silent != nil {
				c.silent(bucket)
			} else {
				bucket.drip.Store(int64(100 * time.Millisecond))
			}
			ctx, leave := context.WithTimeout(t.Context(), 3*allowedHeld)
			defer leave()
			started := time.Now()
			res, err := w.raw(ctx, http.MethodGet, target, "", nil, nil)
			if err != nil {
				t.Fatal(err)
			}
			defer res.Body.Close()
			got := strconv.Itoa(res.StatusCode)
			if c.silent == nil {
				if _, err := io.CopyN(io.Discard, res.Body, mib); err != nil {
					t.Fatal(err)
				}
				bucket.drip.Store(int64(time.Hour))
			}
			if _, err := io.Copy(io.Discard, res.Body); err != nil {
				got = "cut"
			}
			if held := time.Since(started); held > allowedHeld || got != c.want {
				t.Errorf("ended as %q after %s, want %q", got, held, c.want)
			}
		})
	}
}

func TestADownloadThatMakesProgressIsNotCut(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindFakeBucket(t)
	alice := w.register("alice")
	target := w.signedTarget(alice, 9*mib)
	// Nine pauses, each under the silence limit and together past it and past the limit of a call.
	bucket.drip.Store(int64(shortLimits.Silence / 4))
	res, err := w.raw(t.Context(), http.MethodGet, target, "", nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	first, err := io.CopyN(io.Discard, res.Body, mib)
	if err != nil {
		t.Fatal(err)
	}
	// A client that pauses is not a silent bucket.
	time.Sleep(3 * shortLimits.Silence / 2)
	rest, err := io.Copy(io.Discard, res.Body)
	if err != nil || first+rest != 9*mib {
		t.Fatalf("got %d bytes: %v", first+rest, err)
	}
}

func fromNetwork(network int, header map[string]string) map[string]string {
	header["X-Forwarded-For"] = "203.0." + strconv.Itoa(network) + ".7"
	return header
}

// Four photos of 32 people were on the way when the bucket went silent; their apps gave up.
func TestUploadsWorkAgainAfterTheBucketWasSilent(t *testing.T) {
	t.Parallel()
	const people, each, perNetwork = 32, 4, 8
	w, bucket := worldBehindFakeBucket(t)
	type pending struct {
		p       *person
		path    string
		network int
	}
	var all []pending
	for i := range people {
		w.clock.Advance(time.Minute)
		p := w.register("p" + strconv.Itoa(i))
		r := w.newRoom(p)
		for range each {
			all = append(all, pending{p, locationPath(t, w.tusCreate(w.first, p.token, mib, photoTo(day, r))), 1 + i/perNetwork})
		}
	}
	late := w.register("late")
	latePath := locationPath(t, w.tusCreate(w.first, late.token, mib, photoTo(day, w.newRoom(late))))
	probe := func() string {
		return w.outcome(t.Context(), http.MethodHead, latePath, late.token, fromNetwork(200, withHeaders(nil)), nil)
	}

	bucket.silent.Store(true)
	var apps sync.WaitGroup
	for _, u := range all {
		apps.Go(func() {
			ctx, leave := context.WithTimeout(t.Context(), time.Second)
			defer leave()
			w.outcome(ctx, http.MethodPatch, u.path, u.p.token, fromNetwork(u.network, patchHeader(0)), payload(mib, 64))
		})
	}
	apps.Wait()
	bucket.silent.Store(false)

	back := time.Now()
	status := probe()
	for !strings.HasPrefix(status, "200") && time.Since(back) < allowedHeld {
		time.Sleep(100 * time.Millisecond)
		status = probe()
	}
	held, _ := w.leaseRows()
	for held > 0 && time.Since(back) < allowedHeld {
		time.Sleep(100 * time.Millisecond)
		held, _ = w.leaseRows()
	}
	if status != "200" || held != 0 {
		t.Fatalf("%s after the bucket is back: HEAD %s, leases %d", time.Since(back), status, held)
	}
}
