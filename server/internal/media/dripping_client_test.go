package media_test

import (
	"io"
	"net/http"
	"net/http/httptrace"
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type trickle struct {
	data  []byte
	chunk int
	every time.Duration
}

func (s *trickle) Read(p []byte) (int, error) {
	if len(s.data) == 0 {
		return 0, io.EOF
	}
	time.Sleep(s.every)
	n := copy(p[:min(len(p), s.chunk)], s.data)
	s.data = s.data[n:]
	return n, nil
}

// patchStatus is safe off the test goroutine: a request that got no answer is zero.
// held, if not nil, is told once the server reads the body, by when the request holds its slot.
func (w *world) patchStatus(token, path string, body io.Reader, held func()) int {
	ctx := w.t.Context()
	if held != nil {
		ctx = httptrace.WithClientTrace(ctx, &httptrace.ClientTrace{Got100Continue: held})
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodPatch, w.first.app.URL+path, body)
	if err != nil {
		return 0
	}
	for k, v := range patchHeader(0) {
		req.Header.Set(k, v)
	}
	req.Header.Set("Authorization", "Bearer "+token)
	if held != nil {
		req.Header.Set("Expect", "100-continue")
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		return 0
	}
	defer res.Body.Close()
	if res.StatusCode == http.StatusInternalServerError {
		answer, _ := io.ReadAll(res.Body)
		w.t.Logf("PATCH %s: 500 %s", path, answer)
	}
	return res.StatusCode
}

func expectEveryOneCut(t *testing.T, statuses <-chan int, requests int) {
	t.Helper()
	for range requests {
		select {
		case status := <-statuses:
			if status != http.StatusServiceUnavailable {
				t.Fatalf("a dripping request: %d, want 503", status)
			}
		case <-time.After(20 * time.Second):
			t.Fatal("a dripping request got no answer")
		}
	}
}

func TestADrippingUploadLosesItsSlotToSomebodyElse(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{UploadPace: platform.Pace{Rate: mib, Window: 5 * time.Second}})
	data := payload(mib, 71)
	// 8 accounts with 4 open uploads each are the 32 slots of one network.
	const accounts, open = 8, 4
	statuses := make(chan int, accounts*open)
	held := make(chan struct{}, accounts*open)
	var tokens, paths []string
	for i := range accounts {
		p := w.register("dripper" + strconv.Itoa(i))
		a := w.newRoom(p)
		for range open {
			created := mustCreate(t, w.tusCreate(w.first, p.token, int64(len(data)), photoTo(time.Hour, a)))
			tokens, paths = append(tokens, p.token), append(paths, locationPath(t, created))
		}
	}
	bob := w.register("bob")
	b := w.newRoom(bob)
	for i, path := range paths {
		go func() {
			statuses <- w.patchStatus(tokens[i], path, &trickle{data: data, chunk: 1 << 10, every: 100 * time.Millisecond}, func() { held <- struct{}{} })
		}()
	}
	for range paths {
		select {
		case <-held:
		case <-time.After(15 * time.Second):
			t.Fatal("a dripping PATCH did not start")
		}
	}
	if res := w.tusHead(w.first, bob.token, "/media/uploads/00"); res.status != http.StatusTooManyRequests {
		t.Fatalf("with the drippers holding the network: %d, want 429", res.status)
	}

	platformtest.Eventually(t, "a slot of a dripper frees", func() bool {
		return w.tusHead(w.first, bob.token, "/media/uploads/00").status == http.StatusNotFound
	})
	w.upload(bob, photoTo(time.Hour, b), payload(1000, 72))

	expectEveryOneCut(t, statuses, accounts*open)
	token, path := tokens[0], paths[0]
	head := w.tusHead(w.first, token, path)
	if head.status != http.StatusOK || head.offset == 0 {
		t.Fatalf("HEAD of a cut upload: %d, offset %d, want the bytes that arrived", head.status, head.offset)
	}
	done := w.do(w.first, http.MethodPatch, path, token, patchHeader(head.offset), &trickle{data: data[head.offset:], chunk: mib})
	if done.status != http.StatusNoContent || len(done.mediaID) == 0 {
		t.Fatalf("PATCH from offset %d: %d %s", head.offset, done.status, done.body)
	}
}

func TestASlowUploadAboveTheMinimumFinishes(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{UploadPace: platform.Pace{Rate: 32 << 10, Window: 500 * time.Millisecond}})
	alice := w.register("alice")
	data := payload(256<<10, 73)
	path := locationPath(t, mustCreate(t, w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(time.Hour, w.newRoom(alice)))))

	status := w.patchStatus(alice.token, path, &trickle{data: data, chunk: 16 << 10, every: 100 * time.Millisecond}, nil)

	if status != http.StatusNoContent {
		t.Fatalf("PATCH at 160 KiB/s over a minimum of 32 KiB/s: %d, want 204", status)
	}
}

func TestASlowBucketDoesNotCutAFastUpload(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindFakeBucket(t, func(c *platform.Config) { c.S3.Limits = platform.S3Limits{} })
	w.tuning.UploadPace = platform.Pace{Rate: 32 << 10, Window: time.Second}
	paced := w.start()
	alice := w.register("alice")
	path := w.openUpload(alice)
	bucket.holdPart.Store(int64(3 * time.Second))

	res := w.do(paced, http.MethodPatch, path, alice.token, patchHeader(mib), &trickle{data: payload(mib, 74), chunk: mib})

	if res.status != http.StatusNoContent || res.offset != 2*mib {
		t.Fatalf("PATCH with a bucket 3 windows slow: %d %s, offset %d", res.status, res.body, res.offset)
	}
}
