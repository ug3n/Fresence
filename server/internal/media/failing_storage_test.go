package media_test

import (
	"bytes"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

// headOnceFree asks for the offset until no lease of a failed request is in the way.
func (w *world) headOnceFree(p *person, path string) reply {
	w.t.Helper()
	for started := time.Now(); ; time.Sleep(time.Second) {
		head := w.tusHead(w.first, p.token, path)
		if head.status != http.StatusLocked || time.Since(started) > 90*time.Second {
			return head
		}
	}
}

// wantTheUploadEndsAsAnObject does what the client does after a failed chunk: HEAD, then PATCH at that offset.
func (w *world) wantTheUploadEndsAsAnObject(p *person, path string, id, data []byte) {
	w.t.Helper()
	for try := range 4 {
		head := w.headOnceFree(p, path)
		w.t.Logf("try %d: HEAD %d, offset %d of %d, Media-Id %x", try, head.status, head.offset, len(data), head.mediaID)
		if head.status != http.StatusOK || len(head.mediaID) > 0 {
			break
		}
		patch := w.tusPatch(w.first, p.token, path, head.offset, bytes.NewReader(data[head.offset:]))
		w.t.Logf("try %d: PATCH %d, offset %d, Media-Id %x, %s", try, patch.status, patch.offset, patch.mediaID, patch.body)
	}
	res, err := w.getMedia(w.first, p, id)
	if err != nil {
		w.t.Fatalf("the upload never became an object: %v", err)
	}
	if got := w.fetch(w.first, res.GetUrl(), ""); got.status != http.StatusOK || !bytes.Equal(got.body, data) {
		w.t.Fatalf("download: %d, %d of %d bytes", got.status, len(got.body), len(data))
	}
}

func (w *world) wantTheObject(p *person, id, data []byte) {
	w.t.Helper()
	res, err := w.getMedia(w.first, p, id)
	if err != nil {
		w.t.Fatalf("the upload never became an object: %v", err)
	}
	if got := w.fetch(w.first, res.GetUrl(), ""); got.status != http.StatusOK || !bytes.Equal(got.body, data) {
		w.t.Fatalf("download: %d, %d of %d bytes", got.status, len(got.body), len(data))
	}
}

// strandedUpload sends every byte of an upload and loses the answer to its completion.
func (w *world) strandedUpload(bucket *bucketTap, p *person, d declaration, data []byte) (path string, id []byte) {
	w.t.Helper()
	created := w.tusCreate(w.first, p.token, int64(len(data)), d)
	path = locationPath(w.t, created)
	bucket.loseAnswers("CompleteMultipartUpload", 100)
	if res := w.tusPatch(w.first, p.token, path, 0, bytes.NewReader(data)); res.status < http.StatusInternalServerError {
		w.t.Fatalf("patch with a lost completion: %d %s", res.status, res.body)
	}
	bucket.heal()
	return path, created.mediaID
}

func TestAnUploadWhoseCompletionAnswerWasLostBecomesAnObject(t *testing.T) {
	t.Parallel()
	for name, times := range map[string]int{"once": 1, "every try": 100} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w, bucket := worldBehindBucketTap(t)
			alice := w.register("alice")
			data := payload(6*mib, 51)
			created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
			path := locationPath(t, created)

			bucket.loseAnswers("CompleteMultipartUpload", times)
			w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data))
			bucket.heal()

			head := w.headOnceFree(alice, path)
			if head.status != http.StatusOK || head.offset != int64(len(data)) || !bytes.Equal(head.mediaID, created.mediaID) {
				t.Fatalf("head: %d, offset %d, media id %x", head.status, head.offset, head.mediaID)
			}
			w.wantTheObject(alice, created.mediaID, data)
		})
	}
}

func TestAPatchAtTheFullOffsetOfAStrandedUploadFinishesIt(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	alice := w.register("alice")
	data := payload(300_000, 56)
	path, id := w.strandedUpload(bucket, alice, photoTo(day, w.newRoom(alice)), data)

	res := w.tusPatch(w.first, alice.token, path, int64(len(data)), bytes.NewReader(nil))

	if res.status != http.StatusNoContent || res.offset != int64(len(data)) || !bytes.Equal(res.mediaID, id) {
		t.Fatalf("patch: %d %s, offset %d, media id %x", res.status, res.body, res.offset, res.mediaID)
	}
	w.wantTheObject(alice, id, data)
}

func TestRequestsBesideEachOtherFinishAStrandedUploadOnce(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	alice := w.register("alice")
	data := payload(300_000, 57)
	path, id := w.strandedUpload(bucket, alice, photoTo(day, w.newRoom(alice)), data)

	statuses := make(chan int)
	const asked = 6
	for range asked {
		done := w.send(http.MethodHead, path, alice.token, withHeaders(nil), nil)
		go func() { statuses <- <-done }()
	}
	for range asked {
		if status := <-statuses; status != http.StatusOK && status != http.StatusLocked {
			t.Errorf("head answered %d", status)
		}
	}

	if n := w.count(`SELECT count(*) FROM media.objects`); n != 1 {
		t.Fatalf("%d objects", n)
	}
	w.wantTheObject(alice, id, data)
}

func TestAnUploadTheBucketNeverCompletedStartsOver(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	alice := w.register("alice")
	data := payload(300_000, 58)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
	path := locationPath(t, created)
	bucket.refuse("CompleteMultipartUpload", "")
	w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data))
	bucket.heal()

	bucket.refuse("HeadObject", "")
	if head := w.headOnceFree(alice, path); head.status != http.StatusServiceUnavailable || head.header.Get("Upload-Offset") != "" {
		t.Fatalf("head without the bucket: %d, offset %q", head.status, head.header.Get("Upload-Offset"))
	}
	bucket.heal()
	if head := w.headOnceFree(alice, path); head.status != http.StatusNotFound || head.header.Get("Upload-Offset") != "" {
		t.Fatalf("head without the object: %d, offset %q", head.status, head.header.Get("Upload-Offset"))
	}

	w.reservationsReleased()
}

func TestAnUploadWhoseFinishTheDatabaseFailedBecomesAnObject(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	alice := w.register("alice")
	data := payload(300_000, 52)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
	path := locationPath(t, created)

	bucket.afterCall("CompleteMultipartUpload", func(http.ResponseWriter, *httptest.ResponseRecorder) { w.first.app.DB.Down() })
	w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data))
	w.first.app.DB.Up()
	bucket.heal()
	// The pool pings a connection, and so drops a dead one, only after a second idle.
	time.Sleep(time.Second)

	w.wantTheUploadEndsAsAnObject(alice, path, created.mediaID, data)
}

func TestAChunkCutByTheNetworkKeepsWhatArrived(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	data := payload(12*mib, 55)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
	path := locationPath(t, created)
	body, feed := io.Pipe()
	answer := w.send(http.MethodPatch, path, alice.token, withHeaders(map[string]string{
		"Upload-Offset": "0", "Content-Type": "application/offset+octet-stream",
	}), body)
	sent := 5*mib + 700_000
	if _, err := feed.Write(data[:sent]); err != nil {
		t.Fatal(err)
	}
	feed.CloseWithError(io.ErrClosedPipe)
	<-answer

	head := w.headOnceFree(alice, path)
	if head.offset <= 5*mib || head.offset > int64(sent) {
		t.Fatalf("offset after the cut: %d, sent %d", head.offset, sent)
	}
	w.wantTheUploadEndsAsAnObject(alice, path, created.mediaID, data)
}

func TestAnUploadGoesOnAfterItsIncompletePartWasLost(t *testing.T) {
	t.Parallel()
	w, bucket := worldBehindBucketTap(t)
	alice := w.register("alice")
	data := payload(3*mib, 53)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
	path := locationPath(t, created)
	if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data[:mib])); res.status != http.StatusNoContent {
		t.Fatalf("first chunk: %d %s", res.status, res.body)
	}

	bucket.refuse("PutObject part", "")
	res := w.tusPatch(w.first, alice.token, path, mib, bytes.NewReader(data[mib:2*mib]))
	t.Logf("second chunk: %d %s, bucket calls %v", res.status, res.body, bucket.all())
	bucket.heal()

	w.wantTheUploadEndsAsAnObject(alice, path, created.mediaID, data)
}

func TestAPartTheBucketRefusedLeavesNoHoleInTheObject(t *testing.T) {
	t.Parallel()
	for name, c := range map[string]struct{ size, sent, first int }{
		"next part stored":            {size: 12 * mib, sent: 12 * mib},
		"incomplete part stored":      {size: 12 * mib, sent: 5*mib + 700_000},
		"client chunks after a break": {size: 12 * mib, sent: 5*mib + 700_000, first: 4*mib + 700_000},
	} {
		t.Run(name, func(t *testing.T) {
			t.Parallel()
			w, bucket := worldBehindBucketTap(t)
			alice := w.register("alice")
			data := payload(c.size, 54)
			created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, w.newRoom(alice)))
			path := locationPath(t, created)
			if c.first > 0 {
				if res := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data[:c.first])); res.status != http.StatusNoContent {
					t.Fatalf("chunks before the fault: %d %s", res.status, res.body)
				}
			}

			bucket.refuse("UploadPart", "1")
			res := w.tusPatch(w.first, alice.token, path, int64(c.first), bytes.NewReader(data[c.first:c.sent]))
			t.Logf("PATCH: %d %s, bucket calls %v", res.status, res.body, bucket.all())
			bucket.heal()

			w.wantTheUploadEndsAsAnObject(alice, path, created.mediaID, data)
		})
	}
}
