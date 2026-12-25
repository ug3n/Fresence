package infrastructure_test

import (
	"context"
	"encoding/hex"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/tus/tusd/v2/pkg/handler"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

type wallClock struct{}

func (wallClock) Now() time.Time { return time.Now() }

type signedIn struct{ account []byte }

func (s signedIn) Authenticate(context.Context, string) (platform.Principal, error) {
	return platform.Principal{Account: hex.EncodeToString(s.account)}, nil
}

func createAs(t *testing.T, account []byte, store *handler.StoreComposer, id string) error {
	t.Helper()
	var created error
	guard := platform.NewRawGuard(platform.Config{}, signedIn{account}, slog.New(slog.DiscardHandler))
	r := httptest.NewRequestWithContext(t.Context(), http.MethodPost, "/", http.NoBody)
	r.Header.Set("Authorization", "Bearer token")
	answer := httptest.NewRecorder()
	guard.Authenticated(http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		_, created = store.Core.NewUpload(r.Context(), handler.FileInfo{ID: id, Size: 1})
	})).ServeHTTP(answer, r)
	if answer.Code != http.StatusOK {
		t.Fatalf("the guard answered %d", answer.Code)
	}
	return created
}

func TestTriesDuringAnOutageOfTheBucketDoNotUseUpTheUploadsOfTheDay(t *testing.T) {
	t.Parallel()
	cfg, bucket := platformtest.S3(t)
	gone := httptest.NewServer(http.NotFoundHandler())
	gone.Close()
	cfg.Endpoint = gone.URL
	unreachable, err := platform.NewS3(platform.Config{S3: cfg})
	if err != nil {
		t.Fatal(err)
	}
	account := []byte("retrying")
	creations := application.NewCreations(wallClock{})
	freed := application.NewFreed(wallClock{}, application.Settings{})
	for made := int64(0); platform.FairShare(domain.DailyUploads, domain.DailyUploads, made) > 1; made++ {
		creations.Record([]byte("others"))
	}

	if err := createAs(t, account, infrastructure.NewTusStore(unreachable, nil, freed, creations), "01"); err == nil {
		t.Fatal("an unreachable bucket created an upload")
	}
	if err := creations.Admit(account); err != nil {
		t.Fatalf("after a try the bucket never answered the account gets %v", err)
	}
	if err := createAs(t, account, infrastructure.NewTusStore(bucket, nil, freed, creations), "02"); err != nil {
		t.Fatal(err)
	}
	if err := creations.Admit(account); !errors.Is(err, domain.ErrServerQuota) {
		t.Fatalf("after its last upload of the day the account gets %v, want the server quota", err)
	}
}
