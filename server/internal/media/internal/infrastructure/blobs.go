package infrastructure

import (
	"context"
	"encoding/hex"
	"errors"
	"fmt"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"
	"github.com/aws/smithy-go"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	// ObjectPrefix is where finished objects live; the bucket lifecycle rule for 8 days applies to it.
	ObjectPrefix = "media/"
	// UploadPrefix holds the info and incomplete-part objects of tus uploads.
	UploadPrefix = "uploads/"
	// PicturePrefix holds tile pictures; no lifecycle rule of the bucket may cover it.
	PicturePrefix = "pictures/"
)

// Blobs keeps object bytes in the bucket under media/<hex id>, those of a tile picture under pictures/<hex id>.
type Blobs struct {
	s3 *platform.S3
}

func NewBlobs(s3 *platform.S3) *Blobs {
	return &Blobs{s3: s3}
}

func keyOf(id []byte) string { return ObjectPrefix + hex.EncodeToString(id) }

func pictureKey(id []byte) string { return PicturePrefix + hex.EncodeToString(id) }

func (b *Blobs) Keep(ctx context.Context, id []byte) error {
	_, err := b.s3.Client.CopyObject(ctx, &s3.CopyObjectInput{
		Bucket: &b.s3.Bucket, Key: aws.String(pictureKey(id)), CopySource: aws.String(b.s3.Bucket + "/" + keyOf(id)),
	})
	if err != nil {
		return fmt.Errorf("copy object: %w", err)
	}
	return nil
}

func (b *Blobs) DropUploaded(ctx context.Context, id []byte) error {
	return b.deleteKeys(ctx, keyOf(id))
}

func tusKeys(id []byte) []string {
	name := UploadPrefix + hex.EncodeToString(id)
	return []string{name + ".info", name + ".part"}
}

func (b *Blobs) deleteKeys(ctx context.Context, keys ...string) error {
	objects := make([]types.ObjectIdentifier, len(keys))
	for i, k := range keys {
		objects[i] = types.ObjectIdentifier{Key: aws.String(k)}
	}
	out, err := b.s3.Client.DeleteObjects(ctx, &s3.DeleteObjectsInput{
		Bucket: &b.s3.Bucket, Delete: &types.Delete{Objects: objects, Quiet: aws.Bool(true)},
	})
	if err != nil {
		return fmt.Errorf("delete objects: %w", err)
	}
	for _, e := range out.Errors {
		return fmt.Errorf("delete %s: %s: %s: %w", aws.ToString(e.Key), aws.ToString(e.Code), aws.ToString(e.Message), errDeleteRefused)
	}
	return nil
}

var errDeleteRefused = errors.New("bucket refused the delete")

func (b *Blobs) Delete(ctx context.Context, id []byte) error {
	return b.deleteKeys(ctx, append([]string{keyOf(id), pictureKey(id)}, tusKeys(id)...)...)
}

func (b *Blobs) Size(ctx context.Context, id []byte) (int64, error) {
	key := keyOf(id)
	var total int64
	for _, k := range []string{key, pictureKey(id), UploadPrefix + hex.EncodeToString(id) + ".part"} {
		head, err := b.s3.Client.HeadObject(ctx, &s3.HeadObjectInput{Bucket: &b.s3.Bucket, Key: &k})
		var missing *types.NotFound
		switch {
		case errors.As(err, &missing):
		case err != nil:
			return 0, fmt.Errorf("head object: %w", err)
		default:
			total += aws.ToInt64(head.ContentLength)
		}
	}
	uploads, err := b.s3.Client.ListMultipartUploads(ctx, &s3.ListMultipartUploadsInput{Bucket: &b.s3.Bucket, Prefix: &key})
	if err != nil {
		return 0, fmt.Errorf("list multipart uploads: %w", err)
	}
	for _, u := range uploads.Uploads {
		// An upload of domain.MaxObjectBytes has few enough parts for one page.
		parts, err := b.s3.Client.ListParts(ctx, &s3.ListPartsInput{Bucket: &b.s3.Bucket, Key: u.Key, UploadId: u.UploadId})
		if _, gone := errors.AsType[*types.NoSuchUpload](err); gone {
			continue
		}
		if err != nil {
			return 0, fmt.Errorf("list parts: %w", err)
		}
		for _, p := range parts.Parts {
			total += aws.ToInt64(p.Size)
		}
	}
	return total, nil
}

func (b *Blobs) ObjectSize(ctx context.Context, id []byte) (int64, error) {
	head, err := b.s3.Client.HeadObject(ctx, &s3.HeadObjectInput{Bucket: &b.s3.Bucket, Key: aws.String(keyOf(id))})
	var missing *types.NotFound
	switch {
	case errors.As(err, &missing):
		return 0, application.ErrBlobNotFound
	case err != nil:
		return 0, fmt.Errorf("head object: %w", err)
	}
	return aws.ToInt64(head.ContentLength), nil
}

func (b *Blobs) Forget(ctx context.Context, id []byte) error {
	return b.deleteKeys(ctx, tusKeys(id)...)
}

func (b *Blobs) Discard(ctx context.Context, id []byte) error {
	key := keyOf(id)
	uploads, err := b.s3.Client.ListMultipartUploads(ctx, &s3.ListMultipartUploadsInput{Bucket: &b.s3.Bucket, Prefix: &key})
	if err != nil {
		return fmt.Errorf("list multipart uploads: %w", err)
	}
	for _, u := range uploads.Uploads {
		_, err := b.s3.Client.AbortMultipartUpload(ctx, &s3.AbortMultipartUploadInput{Bucket: &b.s3.Bucket, Key: u.Key, UploadId: u.UploadId})
		var gone *types.NoSuchUpload
		if err != nil && !errors.As(err, &gone) {
			return fmt.Errorf("abort multipart upload: %w", err)
		}
	}
	return b.deleteKeys(ctx, tusKeys(id)...)
}

func (b *Blobs) Open(ctx context.Context, id []byte, kind domain.Kind, byteRange string) (application.Blob, error) {
	key := keyOf(id)
	if kind == domain.KindPicture {
		key = pictureKey(id)
	}
	in := &s3.GetObjectInput{Bucket: &b.s3.Bucket, Key: &key}
	if byteRange != "" {
		in.Range = &byteRange
	}
	out, err := b.s3.Client.GetObject(ctx, in)
	var missing *types.NoSuchKey
	var apiErr smithy.APIError
	switch {
	case errors.As(err, &missing):
		return application.Blob{}, application.ErrBlobNotFound
	case errors.As(err, &apiErr) && apiErr.ErrorCode() == "InvalidRange":
		return application.Blob{}, application.ErrRangeInvalid
	case err != nil:
		return application.Blob{}, fmt.Errorf("get object: %w", err)
	}
	return application.Blob{Body: out.Body, Length: aws.ToInt64(out.ContentLength), ContentRange: aws.ToString(out.ContentRange)}, nil
}
