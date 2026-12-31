package media_test

import (
	"bytes"
	"testing"
	"time"

	"connectrpc.com/connect/v2"

	mediav1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func pictureIn(rooms ...room) declaration {
	d := photoTo(0, rooms...)
	d.kind = "picture"
	return d
}

func (w *world) setRooms(p *person, id []byte, rooms ...room) error {
	req := &mediav1.SetMediaRoomsRequest{MediaId: id}
	for _, r := range rooms {
		req.GroupIds = append(req.GroupIds, r.id())
	}
	_, err := w.first.media.SetMediaRooms(w.as(p.token), req)
	return err
}

func TestTilePictureOutlivesPhotosAndTheBucketLifecycle(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")
	picture := payload(200*1024, 30)

	id := w.upload(alice, pictureIn(), picture)

	if keys := w.objectKeys(); len(keys) != 0 {
		t.Fatalf("a picture stayed under the prefix the bucket expires: %v", keys)
	}
	w.clock.Advance(9 * 24 * time.Hour)
	alice.token = w.signIn(alice.actor)
	if got := w.download(alice, id); !bytes.Equal(got, picture) {
		t.Fatal("the owner got other bytes")
	}
	_, err := w.setTTL(alice, id, time.Hour)
	platformtest.Expect(t, err, connect.CodeInvalidArgument, "media_ttl_invalid")
	if err := w.deleteMedia(alice, id); err != nil {
		t.Fatal(err)
	}
	if keys := platformtest.Keys(t, w.bucket, "pictures/"); len(keys) != 0 {
		t.Fatalf("a deleted picture left %v", keys)
	}
}

func TestOwnerReplacesTheRoomsOfATilePicture(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob, carol := w.register("alice"), w.register("bob"), w.register("carol")
	a, b := w.newRoom(alice), w.newRoom(carol)
	w.join(a, alice, bob)
	w.join(b, carol, alice)
	id := w.upload(alice, pictureIn(a), payload(1000, 31))
	if _, err := w.getMedia(w.first, bob, id); err != nil {
		t.Fatal(err)
	}

	if err := w.setRooms(alice, id, b); err != nil {
		t.Fatal(err)
	}

	_, err := w.getMedia(w.first, bob, id)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")
	if _, err := w.getMedia(w.first, carol, id); err != nil {
		t.Fatal(err)
	}
	platformtest.Expect(t, w.setRooms(alice, id, w.newRoom(bob)), connect.CodeNotFound, "media_not_member")
	platformtest.Expect(t, w.setRooms(carol, id, b), connect.CodePermissionDenied, "media_not_owner")
	photo := w.upload(alice, photoTo(time.Hour, a), payload(1000, 32))
	platformtest.Expect(t, w.setRooms(alice, photo, a), connect.CodeInvalidArgument, "media_kind_invalid")
}

func TestTilePictureStaysWhenItsOwnerLeavesTheRoomAndGoesWithTheAccount(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	a := w.newRoom(alice)
	w.join(a, alice, bob)
	picture := w.upload(bob, pictureIn(a), payload(1000, 33))
	w.upload(bob, photoTo(time.Hour, a), payload(1000, 34))

	w.leave(a, bob)

	platformtest.Eventually(t, "the photo of the owner who left is deleted", func() bool { return len(w.objectKeys()) == 0 })
	if _, err := w.getMedia(w.first, bob, picture); err != nil {
		t.Fatal(err)
	}
	_, err := w.getMedia(w.first, alice, picture)
	platformtest.Expect(t, err, connect.CodeNotFound, "media_not_found")

	w.closeAccount(bob)

	platformtest.Eventually(t, "the picture of the closed account is deleted", func() bool {
		return len(platformtest.Keys(t, w.bucket, "pictures/")) == 0
	})
}

func TestTilePictureDeclarationLimits(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice := w.register("alice")

	if got := w.tusCreate(w.first, alice.token, 1<<20+1, pictureIn()); got.status != 413 {
		t.Errorf("over 1 MiB: %d %s", got.status, got.body)
	}
	lived := pictureIn()
	lived.ttl = time.Hour
	if got := w.tusCreate(w.first, alice.token, 1000, lived); got.status != 400 {
		t.Errorf("with a ttl: %d %s", got.status, got.body)
	}
}
