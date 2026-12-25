package media_test

import (
	"bytes"
	"encoding/base64"
	"io"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"net/url"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/aws/aws-sdk-go-v2/service/s3"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func (w *world) bucketBytes(prefix string) (total int64) {
	w.t.Helper()
	out, err := w.bucket.Client.ListObjectsV2(w.t.Context(), &s3.ListObjectsV2Input{Bucket: &w.bucket.Bucket, Prefix: &prefix})
	if err != nil {
		w.t.Fatal(err)
	}
	for _, o := range out.Contents {
		total += *o.Size
	}
	return total
}

func (w *world) infoObjects() string {
	w.t.Helper()
	var all strings.Builder
	for _, key := range platformtest.Keys(w.t, w.bucket, "uploads/") {
		out, err := w.bucket.Client.GetObject(w.t.Context(), &s3.GetObjectInput{Bucket: &w.bucket.Bucket, Key: &key})
		if err != nil {
			w.t.Fatal(err)
		}
		data, err := io.ReadAll(out.Body)
		_ = out.Body.Close()
		if err != nil {
			w.t.Fatal(err)
		}
		all.Write(data)
	}
	return all.String()
}

func TestUploadMetadataFillsTheBucketPastTheQuota(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	for _, size := range []int{4 << 10, 32 << 10, 200 << 10, 600 << 10} {
		junk := "junk " + base64.StdEncoding.EncodeToString([]byte(strings.Repeat("x", size)))
		res := w.do(w.first, http.MethodPost, "/media/uploads/", alice.token, withHeaders(map[string]string{
			"Upload-Length": "1", "Upload-Metadata": photoTo(day, a).header() + "," + junk,
			"Content-Type": "application/offset+octet-stream",
		}), strings.NewReader("x"))
		if res.status != http.StatusRequestEntityTooLarge || !strings.Contains(string(res.body), "media_metadata_too_large") {
			t.Errorf("metadata of %d bytes: create answered %d %s", size, res.status, res.body)
		}
	}
	stored, err := w.census.TotalStoredBytes(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	if held := w.bucketBytes("uploads/"); held > stored+4<<10 {
		t.Fatalf("the bucket holds %d bytes of info objects for %d counted bytes", held, stored)
	}
}

func TestUploadKeepsOnlyTheMetadataItReads(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	created := w.do(w.first, http.MethodPost, "/media/uploads/", alice.token, withHeaders(map[string]string{
		"Upload-Length": "10", "Upload-Metadata": photoTo(day, a).header() + ",junk " + base64.StdEncoding.EncodeToString([]byte("stowaway")),
	}), nil)
	if created.status != http.StatusCreated {
		t.Fatalf("create: %d %s", created.status, created.body)
	}
	if info := w.infoObjects(); !strings.Contains(info, "rooms") || strings.Contains(info, "junk") {
		t.Fatalf("the info object holds %s", info)
	}
}

func TestFinishedUploadKeepsNothingInTheBucketButItsObject(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	data := payload(1000, 3)
	created := w.tusCreate(w.first, alice.token, int64(len(data)), photoTo(day, a))
	path := locationPath(t, created)
	if done := w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(data)); done.status != http.StatusNoContent {
		t.Fatalf("finish: %d %s", done.status, done.body)
	}
	if keys := platformtest.Keys(t, w.bucket, "uploads/"); len(keys) != 0 {
		t.Fatalf("a finished upload left %v", keys)
	}
	head := w.tusHead(w.first, alice.token, path)
	if head.status != http.StatusOK || head.offset != int64(len(data)) || head.header.Get("Upload-Length") != strconv.Itoa(len(data)) || !bytes.Equal(head.mediaID, created.mediaID) {
		t.Fatalf("HEAD after a lost last answer: %d offset %d length %q media id %x", head.status, head.offset, head.header.Get("Upload-Length"), head.mediaID)
	}
}

func TestOneSweepForgetsMoreFinishedUploadsThanABatch(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	a := w.newRoom(alice)
	var paths []string
	for i := range 130 {
		w.clock.Advance(10 * time.Second)
		created := w.tusCreate(w.first, alice.token, 1, photoTo(day, a))
		path := locationPath(t, created)
		if done := w.tusPatch(w.first, alice.token, path, 0, strings.NewReader("x")); done.status != http.StatusNoContent {
			t.Fatalf("upload %d: %d %s", i, done.status, done.body)
		}
		paths = append(paths, path)
	}
	w.clock.Advance(2 * time.Hour)
	w.sweep()
	left := 0
	for _, path := range paths {
		if w.tusHead(w.first, alice.token, path).status != http.StatusNotFound {
			left++
		}
	}
	if left != 0 {
		t.Fatalf("%d finished uploads outlived one sweep", left)
	}
}

// bucketThrough puts a proxy in front of the bucket that runs before ahead of every request.
func bucketThrough(t *testing.T, before func(*http.Request)) func(*platform.Config) {
	t.Helper()
	return func(c *platform.Config) {
		target, err := url.Parse(c.S3.Endpoint)
		if err != nil {
			t.Fatal(err)
		}
		forward := httputil.NewSingleHostReverseProxy(target)
		srv := httptest.NewServer(http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
			before(r)
			forward.ServeHTTP(rw, r)
		}))
		t.Cleanup(srv.Close)
		c.S3.Endpoint = srv.URL
	}
}

func TestHeadThatWaitedOutTheFinishingPatchFindsTheUploadComplete(t *testing.T) {
	t.Parallel()
	completing, release := make(chan struct{}), make(chan struct{})
	w := newWorld(t, bucketThrough(t, func(r *http.Request) {
		if r.Method == http.MethodPost && r.URL.Query().Has("uploadId") {
			close(completing)
			select {
			case <-release:
			case <-t.Context().Done():
			}
		}
	}))
	alice := w.register("alice")
	a := w.newRoom(alice)
	path := locationPath(t, w.tusCreate(w.first, alice.token, 10, photoTo(day, a)))
	patched, asked := make(chan reply, 1), make(chan reply, 1)
	go func() { patched <- w.tusPatch(w.first, alice.token, path, 0, bytes.NewReader(payload(10, 5))) }()
	<-completing
	go func() { asked <- w.tusHead(w.first, alice.token, path) }()
	platformtest.Eventually(t, "the HEAD waits for the lease", func() bool { _, waiting := w.leaseRows(); return waiting > 0 })
	close(release)
	if done := <-patched; done.status != http.StatusNoContent {
		t.Fatalf("patch: %d %s", done.status, done.body)
	}
	if head := <-asked; head.status != http.StatusOK || head.offset != 10 {
		t.Fatalf("HEAD: %d offset %d", head.status, head.offset)
	}
}
