package media_test

import (
	"bytes"
	"io"
	"net/http"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestUploadResumesOnAnotherReplicaAfterNetworkSwitch(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.start()
	alice := w.register("alice")
	a := w.newRoom(alice)
	clip := payload(8*mib, 1)
	d := declaration{kind: "clip", rooms: [][]byte{a.id()}, ttl: time.Hour}

	created := w.tusCreate(w.first, alice.token, int64(len(clip)), d)
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	path := locationPath(t, created)
	half := 4 * mib
	if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(clip[:half])); res.status != http.StatusNoContent || res.offset != int64(half) {
		t.Fatalf("first half: %d offset %d %s", res.status, res.offset, res.body)
	}

	head := w.tusHead(second, alice.token, path)
	if head.status != http.StatusOK || head.offset != int64(half) {
		t.Fatalf("offset on the second replica: %d %d, want %d", head.status, head.offset, half)
	}
	done := w.tusPatch(second, alice.token, path, head.offset, bytes.NewReader(clip[head.offset:]))
	if done.status != http.StatusNoContent || done.offset != int64(len(clip)) || !bytes.Equal(done.mediaID, created.mediaID) {
		t.Fatalf("second half: %d offset %d %s", done.status, done.offset, done.body)
	}
	if got := w.download(alice, done.mediaID); !bytes.Equal(got, clip) {
		t.Fatalf("finished object is %d bytes that differ from the %d uploaded", len(got), len(clip))
	}
}

func TestConcurrentWritesToOneUploadDoNotCorruptIt(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.start()
	alice := w.register("alice")
	a := w.newRoom(alice)
	data := payload(6*mib, 2)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(time.Hour, a))
	path := locationPath(t, created)

	slow, writer := io.Pipe()
	var holding sync.WaitGroup
	holding.Add(1)
	rivalWaits := make(chan struct{})
	go func() {
		_, _ = writer.Write(data[:mib])
		holding.Done()
		<-rivalWaits
		_, _ = writer.Write(data[mib : 3*mib])
		_ = writer.Close()
	}()
	var statuses [2]int
	var done sync.WaitGroup
	done.Go(func() { statuses[0] = w.tusPatch(w.first, alice.token, path, 0, slow).status })
	holding.Wait()
	done.Go(func() { statuses[1] = w.tusPatch(second, alice.token, path, 0, bytes.NewReader(data[:3*mib])).status })
	platformtest.Eventually(t, "the second PATCH waits for the lease of the first", func() bool {
		_, waiting := w.leaseRows()
		return waiting == 1
	})
	close(rivalWaits)
	done.Wait()

	wins := 0
	for _, s := range statuses {
		if s == http.StatusNoContent {
			wins++
		}
	}
	if wins != 1 {
		t.Fatalf("statuses %v: want exactly one write to win", statuses)
	}
	head := w.tusHead(second, alice.token, path)
	if head.offset != int64(3*mib) {
		t.Fatalf("offset %d after the race, want %d", head.offset, 3*mib)
	}
	finish := w.tusPatch(second, alice.token, path, head.offset, bytes.NewReader(data[3*mib:]))
	if finish.status != http.StatusNoContent {
		t.Fatalf("finish: %d %s", finish.status, finish.body)
	}
	if got := w.download(alice, finish.mediaID); !bytes.Equal(got, data) {
		t.Fatal("the stored bytes differ from the uploaded ones")
	}
}

func TestCreationNeedsRoomsKindAndLifetime(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a, b := w.newRoom(alice), w.newRoom(bob)

	for _, tc := range []struct {
		name  string
		token string
		size  int64
		d     declaration
		want  int
		body  string
	}{
		{"room the uploader is not in", alice.token, 10, photoTo(time.Hour, a, b), http.StatusNotFound, "media_not_member"},
		{"no rooms", alice.token, 10, declaration{kind: "photo", ttl: time.Hour}, http.StatusBadRequest, "media_rooms_invalid"},
		{"unknown kind", alice.token, 10, declaration{kind: "gif", rooms: [][]byte{a.id()}, ttl: time.Hour}, http.StatusBadRequest, "media_kind_invalid"},
		{"lifetime over 7 days", alice.token, 10, photoTo(7*24*time.Hour+time.Second, a), http.StatusBadRequest, "media_ttl_invalid"},
		{"no credentials", "", 10, photoTo(time.Hour, a), http.StatusUnauthorized, ""},
	} {
		res := w.tusCreate(w.first, tc.token, tc.size, tc.d)
		if res.status != tc.want || !strings.Contains(string(res.body), tc.body) {
			t.Errorf("%s: got %d %q, want %d naming %q", tc.name, res.status, res.body, tc.want, tc.body)
		}
	}
	if keys := platformtest.Keys(t, w.bucket, ""); len(keys) != 0 {
		t.Fatalf("refused uploads left %v in the bucket", keys)
	}
}

func TestAnUploadOf16MiBIsAcceptedAndOneByteMoreIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	clip := declaration{kind: "clip", rooms: [][]byte{w.newRoom(alice).id()}, ttl: time.Hour}

	if res := w.tusCreate(w.first, alice.token, 16*mib, clip); res.status != http.StatusCreated {
		t.Errorf("16 MiB: got %d %s, want 201", res.status, res.body)
	}
	res := w.tusCreate(w.first, alice.token, 16*mib+1, clip)
	if res.status != http.StatusRequestEntityTooLarge || !strings.Contains(string(res.body), "media_too_large") || !strings.Contains(string(res.body), "16 MiB") {
		t.Errorf("16 MiB plus one byte: got %d %s, want 413 media_too_large", res.status, res.body)
	}
}

func TestOnlyTheCreatorTouchesAnUnfinishedUpload(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	path := locationPath(t, w.tusCreate(w.first, alice.token, 100, photoTo(time.Hour, a)))

	if res := w.tusHead(w.first, bob.token, path); res.status != http.StatusNotFound {
		t.Errorf("a member peeking at the upload: %d, want 404", res.status)
	}
	if res := w.tusPatch(w.first, bob.token, path, 0, bytes.NewReader(make([]byte, 100))); res.status != http.StatusNotFound {
		t.Errorf("a member appending to the upload: %d, want 404", res.status)
	}
	if res := w.do(w.first, http.MethodDelete, path, bob.token, withHeaders(nil), nil); res.status != http.StatusNotFound {
		t.Errorf("a member terminating the upload: %d, want 404", res.status)
	}
	if res := w.tusHead(w.first, "", path); res.status != http.StatusUnauthorized {
		t.Errorf("no token: %d, want 401", res.status)
	}
	if res := w.tusHead(w.first, alice.token, path); res.status != http.StatusOK {
		t.Errorf("the creator: %d, want 200", res.status)
	}
}

// fillStored stores 55 MiB for p, so that three more 12 MiB reservations fit under the quota and a fourth does not.
func (w *world) fillStored(p *person, r room) {
	w.t.Helper()
	for i := range 5 {
		w.upload(p, photoTo(day, r), payload(11*mib, uint64(300+i)))
	}
}

func (w *world) expectQuotaRefusal(p *person, r room) {
	w.t.Helper()
	res := w.tusCreate(w.first, p.token, 12*mib, photoTo(time.Hour, r))
	if res.status != http.StatusTooManyRequests || !strings.Contains(string(res.body), "media_quota") {
		w.t.Fatalf("reservation over the quota: %d %s, want 429 media_quota", res.status, res.body)
	}
}

func TestAbandonedUploadIsDiscardedAndStopsCountingAgainstTheQuota(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	d := photoTo(time.Hour, a)
	w.fillStored(alice, a)

	var first string
	for range 3 {
		res := w.tusCreate(w.first, alice.token, 12*mib, d)
		if res.status != http.StatusCreated {
			t.Fatalf("create: %d %s", res.status, res.body)
		}
		if first == "" {
			first = locationPath(t, res)
		}
	}
	if res := w.tusPatch(w.first, alice.token, first, 0, bytes.NewReader(payload(6*mib, 3))); res.status != http.StatusNoContent {
		t.Fatalf("half an upload: %d %s", res.status, res.body)
	}
	w.expectQuotaRefusal(alice, a)

	w.clock.Advance(61 * time.Minute)
	w.sweep()

	if keys := platformtest.Keys(t, w.bucket, "uploads/"); len(keys) != 0 {
		t.Fatalf("abandoned and finished uploads left %v in the bucket", keys)
	}
	if keys := w.objectKeys(); len(keys) != 5 {
		t.Fatalf("the sweep must keep the 5 stored objects, bucket has %v", keys)
	}
	parts, err := w.bucket.Client.ListMultipartUploads(t.Context(), &s3.ListMultipartUploadsInput{Bucket: &w.bucket.Bucket})
	if err != nil || len(parts.Uploads) != 0 {
		t.Fatalf("multipart uploads left: %v, %v", parts.Uploads, err)
	}
	if res := w.tusCreate(w.first, alice.token, 12*mib, d); res.status != http.StatusCreated {
		t.Fatalf("after the sweep: %d %s, want the reservations released", res.status, res.body)
	}
	if res := w.tusHead(w.first, alice.token, first); res.status != http.StatusNotFound {
		t.Fatalf("the discarded upload answers %d, want 404", res.status)
	}
}

func TestTerminatingAnUploadReleasesItsQuota(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.fillStored(alice, a)
	var paths []string
	for range 3 {
		paths = append(paths, locationPath(t, w.tusCreate(w.first, alice.token, 12*mib, photoTo(time.Hour, a))))
	}
	w.expectQuotaRefusal(alice, a)
	if res := w.do(w.first, http.MethodDelete, paths[0], alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
		t.Fatalf("terminate: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, alice.token, 12*mib, photoTo(time.Hour, a)); res.status != http.StatusCreated {
		t.Fatalf("after terminating one: %d %s", res.status, res.body)
	}
}

func TestConcurrentCreatesRaceTheQuota(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	w.fillStored(alice, a)

	var results [4]reply
	var wg sync.WaitGroup
	for i := range results {
		wg.Go(func() { results[i] = w.tusCreate(w.first, alice.token, 12*mib, photoTo(time.Hour, a)) })
	}
	wg.Wait()

	created := 0
	for _, res := range results {
		switch {
		case res.status == http.StatusCreated:
			created++
		case res.status != http.StatusTooManyRequests || !strings.Contains(string(res.body), "media_quota"):
			t.Fatalf("a racing create: %d %s", res.status, res.body)
		}
	}
	if created != 3 {
		t.Fatalf("%d of 4 racing reservations succeeded with 45 MiB left, want exactly 3", created)
	}
}

func TestAnAccountHoldsFourOpenUploads(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	d := photoTo(time.Hour, a)

	var results [6]reply
	var wg sync.WaitGroup
	for i := range results {
		wg.Go(func() { results[i] = w.tusCreate(w.first, alice.token, 100, d) })
	}
	wg.Wait()
	var paths []string
	for _, res := range results {
		switch {
		case res.status == http.StatusCreated:
			paths = append(paths, locationPath(t, res))
		case res.status != http.StatusTooManyRequests || !strings.Contains(string(res.body), "media_upload_quota"):
			t.Fatalf("a racing create: %d %s, want 201 or 429 media_upload_quota", res.status, res.body)
		}
	}
	if len(paths) != 4 {
		t.Fatalf("%d of 6 racing creates succeeded, want exactly 4", len(paths))
	}
	if res := w.tusCreate(w.first, bob.token, 100, d); res.status != http.StatusCreated {
		t.Fatalf("another account's limit is its own: %d %s", res.status, res.body)
	}

	if res := w.tusPatch(w.first, alice.token, paths[0], 0, bytes.NewReader(make([]byte, 100))); res.status != http.StatusNoContent {
		t.Fatalf("finish one: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, alice.token, 100, d); res.status != http.StatusCreated {
		t.Fatalf("a finished upload is not open: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, alice.token, 100, d); res.status != http.StatusTooManyRequests {
		t.Fatalf("a fifth open upload: %d %s, want 429", res.status, res.body)
	}
	if res := w.do(w.first, http.MethodDelete, paths[1], alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
		t.Fatalf("terminate: %d %s", res.status, res.body)
	}
	if res := w.tusCreate(w.first, alice.token, 100, d); res.status != http.StatusCreated {
		t.Fatalf("after terminating one: %d %s", res.status, res.body)
	}
}

type pausedReader struct {
	r    io.Reader
	wait time.Duration
	once sync.Once
}

func (p *pausedReader) Read(b []byte) (int, error) {
	p.once.Do(func() { time.Sleep(p.wait) })
	return p.r.Read(b)
}

func TestParallelUploadsFinishOnASmallConnectionPool(t *testing.T) {
	t.Parallel()
	w := newWorld(t, poolOf(2))
	alice := w.register("alice")
	a := w.newRoom(alice)
	const uploads = 4
	datas, paths := make([][]byte, uploads), make([]string, uploads)
	for i := range uploads {
		datas[i] = payload(3*mib, uint64(40+i))
		paths[i] = locationPath(t, w.tusCreate(w.first, alice.token, int64(len(datas[i])), photoTo(time.Hour, a)))
	}

	var results [uploads]reply
	var wg sync.WaitGroup
	for i := range uploads {
		wg.Go(func() {
			body := io.MultiReader(bytes.NewReader(datas[i][:mib]), &pausedReader{r: bytes.NewReader(datas[i][mib:]), wait: 300 * time.Millisecond})
			results[i] = w.tusPatch(w.first, alice.token, paths[i], 0, body)
		})
	}
	finished := make(chan struct{})
	go func() { wg.Wait(); close(finished) }()
	select {
	case <-finished:
	case <-time.After(40 * time.Second):
		t.Fatal("4 parallel uploads on a pool of 2 connections did not finish: the server is stalled")
	}

	for i, res := range results {
		if res.status != http.StatusNoContent || len(res.mediaID) == 0 {
			t.Fatalf("upload %d: %d %s", i, res.status, res.body)
		}
		if got := w.download(alice, res.mediaID); !bytes.Equal(got, datas[i]) {
			t.Fatalf("upload %d stored other bytes", i)
		}
	}
}

func TestFinishedUploadAnswersHeadToItsCreatorForAnHour(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	second := w.start()
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	data := payload(1000, 21)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, a))
	path := locationPath(t, created)
	done := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data))
	if done.status != http.StatusNoContent {
		t.Fatalf("finish: %d %s", done.status, done.body)
	}

	head := w.tusHead(second, alice.token, path)
	if head.status != http.StatusOK || head.offset != int64(len(data)) || !bytes.Equal(head.mediaID, done.mediaID) {
		t.Fatalf("creator HEAD after the finish: %d offset %d media id %x, want 200 offset %d media id %x", head.status, head.offset, head.mediaID, len(data), done.mediaID)
	}
	if res := w.tusHead(second, bob.token, path); res.status != http.StatusNotFound {
		t.Fatalf("a member's HEAD of a finished upload: %d, want 404", res.status)
	}
	if res := w.tusPatch(second, alice.token, path, int64(len(data)), bytes.NewReader([]byte{1})); res.status != http.StatusNotFound {
		t.Fatalf("PATCH to a finished upload: %d, want 404", res.status)
	}
	if res := w.do(second, http.MethodDelete, path, alice.token, withHeaders(nil), nil); res.status != http.StatusNotFound {
		t.Fatalf("DELETE of a finished upload: %d, want 404", res.status)
	}

	w.clock.Advance(59 * time.Minute)
	w.sweep()
	if res := w.tusHead(second, alice.token, path); res.status != http.StatusOK {
		t.Fatalf("HEAD after 59 minutes: %d, want 200", res.status)
	}
	w.clock.Advance(2 * time.Minute)
	w.sweep()
	if res := w.tusHead(second, alice.token, path); res.status != http.StatusNotFound {
		t.Fatalf("HEAD after an hour: %d, want 404", res.status)
	}
	if got := w.download(alice, done.mediaID); !bytes.Equal(got, data) {
		t.Fatal("the object must outlive its reservation")
	}
	if keys := platformtest.Keys(t, w.bucket, "uploads/"); len(keys) != 0 {
		t.Fatalf("the dropped reservation left %v", keys)
	}
}

func TestIdleSweepLeavesAnUploadWithARequestInFlight(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	data := payload(6*mib, 22)
	path := locationPath(t, w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(time.Hour, a)))

	slow, writer := io.Pipe()
	resume := make(chan struct{})
	started := make(chan struct{})
	go func() {
		_, _ = writer.Write(data[:mib])
		close(started)
		<-resume
		_, _ = writer.Write(data[mib:])
		_ = writer.Close()
	}()
	result := make(chan reply, 1)
	go func() { result <- w.tusPatch(w.first, alice.token, path, 0, slow) }()
	<-started
	platformtest.Eventually(t, "the PATCH holds the lease of the upload", func() bool {
		held, _ := w.leaseRows()
		return held == 1
	})

	w.clock.Advance(61 * time.Minute)
	w.sweep()
	close(resume)

	res := <-result
	if res.status != http.StatusNoContent || len(res.mediaID) == 0 {
		t.Fatalf("the PATCH that was in flight during the sweep: %d %s", res.status, res.body)
	}
	if got := w.download(alice, res.mediaID); !bytes.Equal(got, data) {
		t.Fatal("the stored bytes differ from the uploaded ones")
	}
}

func TestRefusedCreationWithUploadHoldsNoSlot(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	d := photoTo(time.Hour, a)
	for range 3 {
		locationPath(t, w.tusCreate(w.first, alice.token, 100, d))
	}
	d.token = "00112233445566778899aabbccddeeff"
	overlong := w.do(w.first, http.MethodPost, "/media/uploads/", alice.token, withHeaders(map[string]string{
		"Upload-Length": "16", "Upload-Metadata": d.header(), "Content-Type": "application/offset+octet-stream",
	}), bytes.NewReader(make([]byte, 24)))
	if overlong.status != http.StatusRequestEntityTooLarge {
		t.Fatalf("24 bytes into a creation of 16: %d %s, want 413", overlong.status, overlong.body)
	}
	if res := w.tusCreate(w.first, alice.token, 100, d); res.status != http.StatusCreated {
		t.Fatalf("the fourth upload after a refused creation: %d %s", res.status, res.body)
	}
}

func TestUploadsDoNotAdvertiseDeferredLength(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	res := w.do(w.first, http.MethodOptions, "/media/uploads/", alice.token, withHeaders(nil), nil)
	if ext := res.header.Get("Tus-Extension"); ext == "" || strings.Contains(ext, "creation-defer-length") {
		t.Fatalf("Tus-Extension %q", ext)
	}
}

func TestPatchPastTheDeclaredLengthIsRefused(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	path := locationPath(t, w.tusCreate(w.first, alice.token, 100, photoTo(time.Hour, a)))

	res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(make([]byte, 101)))
	if res.status != http.StatusRequestEntityTooLarge {
		t.Fatalf("101 bytes into an upload of 100: %d %s, want 413", res.status, res.body)
	}
	if head := w.tusHead(w.first, alice.token, path); head.status != http.StatusOK || head.offset != 0 {
		t.Fatalf("after the refusal: %d offset %d, want the upload untouched", head.status, head.offset)
	}
	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("a refused PATCH produced %v", keys)
	}
	if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(make([]byte, 100))); res.status != http.StatusNoContent {
		t.Fatalf("the exact length afterwards: %d %s", res.status, res.body)
	}
}

func TestAnUploadIsFoundByItsTokenForItsOwnerOnly(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	bob := w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	d := photoTo(time.Hour, a)
	d.token = "00112233445566778899aabbccddeeff"
	byToken := "/media/uploads/~" + d.token

	path := locationPath(t, mustCreate(t, w.tusCreate(w.first, alice.token, 100, d)))

	if res := w.do(w.first, http.MethodDelete, byToken, bob.token, withHeaders(nil), nil); res.status != http.StatusNotFound {
		t.Errorf("a member discarding by the token of another account: %d, want 404", res.status)
	}
	if res := w.tusHead(w.first, alice.token, path); res.status != http.StatusOK {
		t.Fatalf("the upload after a foreign discard: %d, want it untouched", res.status)
	}
	if res := w.tusCreate(w.first, alice.token, 100, d); res.status != http.StatusConflict || !strings.Contains(string(res.body), "media_token_in_use") {
		t.Errorf("a second create with the same token: %d %s, want 409 media_token_in_use", res.status, res.body)
	}
	if parts := w.multipartUploads(); len(parts) != 1 {
		t.Fatalf("a refused second create left %d multipart uploads, want the first only", len(parts))
	}
	if res := w.do(w.first, http.MethodDelete, byToken, alice.token, withHeaders(nil), nil); res.status != http.StatusNoContent {
		t.Fatalf("the owner discarding by token: %d %s, want 204", res.status, res.body)
	}
	if res := w.tusHead(w.first, alice.token, path); res.status != http.StatusNotFound {
		t.Errorf("the discarded upload answers %d, want 404", res.status)
	}
	platformtest.Eventually(t, "the janitor aborts the multipart upload of the discarded one", func() bool {
		return len(w.multipartUploads()) == 0
	})
	if res := w.do(w.first, http.MethodDelete, byToken, alice.token, withHeaders(nil), nil); res.status != http.StatusNotFound {
		t.Errorf("discarding twice: %d, want 404", res.status)
	}
	mustCreate(t, w.tusCreate(w.first, alice.token, 100, d))

	bad := photoTo(time.Hour, a)
	bad.token = "not-hex"
	if res := w.tusCreate(w.first, alice.token, 100, bad); res.status != http.StatusBadRequest || !strings.Contains(string(res.body), "media_token_invalid") {
		t.Errorf("a malformed token: %d %s, want 400 media_token_invalid", res.status, res.body)
	}
}

func mustCreate(t *testing.T, res reply) reply {
	t.Helper()
	if res.status != http.StatusCreated {
		t.Fatalf("create: %d %s", res.status, res.body)
	}
	return res
}

func (w *world) multipartUploads() []types.MultipartUpload {
	w.t.Helper()
	parts, err := w.bucket.Client.ListMultipartUploads(w.t.Context(), &s3.ListMultipartUploadsInput{Bucket: &w.bucket.Bucket})
	if err != nil {
		w.t.Fatal(err)
	}
	return parts.Uploads
}

func TestUploadIdGluedFromTwoAccountsIsNotFound(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	f, g := w.register("f"), w.register("g")
	rf, rg := w.newRoom(f), w.newRoom(g)
	const size = 11 * mib
	data := payload(size, 7)
	fPath := locationPath(t, w.tusCreate(w.first, f.token, size, photoTo(time.Hour, rf)))
	gPath := locationPath(t, w.tusCreate(w.first, g.token, size, photoTo(time.Hour, rg)))
	if res := w.tusPatch(w.first, f.token, fPath, 0, bytes.NewReader(data[:size/2])); res.status != http.StatusNoContent {
		t.Fatalf("f first half: %d %s", res.status, res.body)
	}
	gObject, _, _ := strings.Cut(strings.TrimPrefix(gPath, "/media/uploads/"), "+")
	_, fMultipart, _ := strings.Cut(strings.TrimPrefix(fPath, "/media/uploads/"), "+")
	glued := "/media/uploads/" + gObject + "+" + fMultipart

	if res := w.tusHead(w.first, g.token, glued); res.status != http.StatusNotFound {
		t.Errorf("HEAD of the glued id: %d, want 404", res.status)
	}
	if res := w.tusPatch(w.first, g.token, glued, 0, bytes.NewReader(data)); res.status != http.StatusNotFound {
		t.Errorf("PATCH of the glued id: %d, want 404", res.status)
	}
	if res := w.do(w.first, http.MethodDelete, glued, g.token, withHeaders(nil), nil); res.status != http.StatusNotFound {
		t.Errorf("DELETE of the glued id: %d, want 404", res.status)
	}

	if res := w.tusHead(w.first, f.token, fPath); res.status != http.StatusOK || res.offset != size/2 {
		t.Fatalf("f's upload after the attempts: %d at %d, want 200 at %d", res.status, res.offset, size/2)
	}
	done := w.tusPatch(w.first, f.token, fPath, size/2, bytes.NewReader(data[size/2:]))
	if done.status != http.StatusNoContent || len(done.mediaID) == 0 {
		t.Fatalf("f finishing: %d %s", done.status, done.body)
	}
	if got := w.download(f, done.mediaID); !bytes.Equal(got, data) {
		t.Error("f's object differs from what f sent")
	}
	if res := w.tusPatch(w.first, g.token, gPath, 0, bytes.NewReader(data)); res.status != http.StatusNoContent {
		t.Errorf("g's own upload: %d %s", res.status, res.body)
	}
}
