package infrastructure_test

import (
	"errors"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestAReservationClosedWithItsAccountCannotBeFinished(t *testing.T) {
	t.Parallel()
	store := infrastructure.NewStore(newPool(t, platformtest.Postgres(t)))
	upload := application.Upload{
		ID: []byte("upload"), Owner: []byte("owner"), Device: []byte("device"),
		Declaration: domain.Declaration{Kind: domain.KindPhoto, Rooms: [][]byte{[]byte("room")}, TTL: time.Hour, Size: 1},
	}
	if err := store.Reserve(t.Context(), upload, time.Now()); err != nil {
		t.Fatal(err)
	}

	if err := store.CloseUploadsOf(t.Context(), upload.Owner); err != nil {
		t.Fatal(err)
	}

	if err := store.Finish(t.Context(), upload.ID, time.Now()); !errors.Is(err, application.ErrUploadNotFound) {
		t.Fatalf("finishing a closed reservation: %v", err)
	}
}
