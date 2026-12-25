package infrastructure

import (
	"bytes"
	"context"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"strings"
	"sync"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/tus/tusd/v2/pkg/handler"
	"github.com/tus/tusd/v2/pkg/s3store"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	partSize = 5 << 20
	// partSuffix ends the key of an incomplete-part object.
	partSuffix = ".part"
)

// ownMultipart answers not found for a tus id whose multipart part is not the one in the upload's info
// object: s3store trusts the id, so "<own object>+<someone else's multipart>" would reach a foreign upload.
// Its uploads are inOrder, which tusd's type assertions do not know, so every extension it serves unwraps.
type ownMultipart struct {
	s3        s3store.S3Store
	creations *application.Creations
}

func (s ownMultipart) NewUpload(ctx context.Context, info handler.FileInfo) (handler.Upload, error) {
	upload, err := s.s3.NewUpload(ctx, info)
	if err != nil {
		return nil, err //nolint:wrapcheck // tusd reads the store's own error
	}
	if account, ok := uploaderOf(ctx); ok {
		s.creations.Record(account)
	}
	return inOrder{upload}, nil
}

// uploaderOf reads the account out of the context of a request: only the creator of an upload reaches tusd with it.
func uploaderOf(ctx context.Context) ([]byte, bool) {
	principal, _ := platform.PrincipalFrom(ctx)
	account, err := hex.DecodeString(principal.Account)
	return account, err == nil
}

func (s ownMultipart) AsTerminatableUpload(upload handler.Upload) handler.TerminatableUpload {
	if ordered, ok := upload.(inOrder); ok {
		upload = ordered.Upload
	}
	return s.s3.AsTerminatableUpload(upload)
}

func (s ownMultipart) GetUpload(ctx context.Context, id string) (handler.Upload, error) {
	upload, err := s.s3.GetUpload(ctx, id)
	if err != nil {
		return nil, err //nolint:wrapcheck // tusd tells a missing upload by its own error
	}
	info, err := upload.GetInfo(ctx)
	if err != nil {
		return nil, err //nolint:wrapcheck // tusd tells a missing upload by its own error
	}
	if info.ID != id {
		return nil, handler.ErrNotFound
	}
	return inOrder{upload}, nil
}

// inOrder hands s3store one part at a time: it sends the pieces of a chunk in parallel, goes on after one the
// bucket refused and takes the sum of the stored sizes for the offset, so a piece behind a missing one is a hole.
type inOrder struct{ handler.Upload }

func (u inOrder) WriteChunk(ctx context.Context, offset int64, src io.Reader) (int64, error) {
	var written int64
	next := make([]byte, 1)
	for {
		_, err := io.ReadFull(src, next)
		if errors.Is(err, io.EOF) {
			return written, nil
		}
		if err != nil {
			return written, fmt.Errorf("read chunk: %w", err)
		}
		// Every stored part is partSize long, so the rest of the offset is the incomplete part.
		room := partSize - (offset+written)%partSize
		n, err := u.Upload.WriteChunk(ctx, offset+written, io.MultiReader(bytes.NewReader(next), io.LimitReader(src, room-1)))
		written += n
		if err != nil {
			return written, err //nolint:wrapcheck // tusd reads the store's own error
		}
	}
}

// countedParts records in Freed an incomplete-part object that tusd deletes to write it again or to promote it.
// tusd downloads the object before it deletes it, which is where its size shows.
type countedParts struct {
	s3store.S3API
	freed *application.Freed
	sizes sync.Map
}

func (c *countedParts) GetObject(ctx context.Context, in *s3.GetObjectInput, opts ...func(*s3.Options)) (*s3.GetObjectOutput, error) {
	out, err := c.S3API.GetObject(ctx, in, opts...)
	if key := aws.ToString(in.Key); err == nil && strings.HasSuffix(key, partSuffix) {
		c.sizes.Store(key, aws.ToInt64(out.ContentLength))
	}
	return out, err //nolint:wrapcheck // tusd tells a missing object by its own error
}

func (c *countedParts) DeleteObject(ctx context.Context, in *s3.DeleteObjectInput, opts ...func(*s3.Options)) (*s3.DeleteObjectOutput, error) {
	out, err := c.S3API.DeleteObject(ctx, in, opts...)
	size, downloaded := c.sizes.LoadAndDelete(aws.ToString(in.Key))
	if bytes, ok := size.(int64); err == nil && downloaded && ok {
		if account, known := uploaderOf(ctx); known {
			c.freed.PartReplaced(account, bytes)
		}
	}
	return out, err //nolint:wrapcheck // tusd reads the store's own error
}

// NewTusStore is tusd's S3 store with the shared Postgres locker. Parts below the 5 MiB minimum of S3
// are kept as incomplete-part objects, so chunks of any size resume on any replica.
func NewTusStore(bucket *platform.S3, locker *Locker, freed *application.Freed, creations *application.Creations) *handler.StoreComposer {
	store := s3store.New(bucket.Bucket, &countedParts{S3API: bucket.Client, freed: freed})
	store.ObjectPrefix = ObjectPrefix
	store.MetadataObjectPrefix = UploadPrefix
	store.MinPartSize = partSize
	store.PreferredPartSize = partSize
	store.MaxPartSize = domain.MaxObjectBytes
	store.MaxBufferedParts = 2
	composer := handler.NewStoreComposer()
	// No length deferrer: an upload declares its length at creation.
	own := ownMultipart{s3: store, creations: creations}
	composer.UseCore(own)
	composer.UseTerminater(own)
	composer.UseLocker(locker)
	return composer
}
