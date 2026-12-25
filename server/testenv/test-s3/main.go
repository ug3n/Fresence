package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/credentials"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"
)

var errUsage = errors.New("usage: test-s3 {create|drop} <bucket>")

func main() {
	ctx, cancel := context.WithTimeout(context.Background(), time.Minute)
	defer cancel()
	if err := run(ctx, os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "test-s3:", err)
		os.Exit(1)
	}
}

func run(ctx context.Context, args []string) error {
	if len(args) != 2 || (args[0] != "create" && args[0] != "drop") {
		return errUsage
	}
	client := s3.New(s3.Options{
		BaseEndpoint:               aws.String(os.Getenv("FRESENCE_S3_ENDPOINT")),
		Region:                     "us-east-1",
		Credentials:                credentials.NewStaticCredentialsProvider(os.Getenv("FRESENCE_S3_ACCESS_KEY"), os.Getenv("FRESENCE_S3_SECRET_KEY"), ""),
		UsePathStyle:               true,
		RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
		ResponseChecksumValidation: aws.ResponseChecksumValidationWhenRequired,
	})
	bucket := &args[1]
	if args[0] == "create" {
		_, err := client.CreateBucket(ctx, &s3.CreateBucketInput{Bucket: bucket})
		return wrap("create bucket", err)
	}
	if err := empty(ctx, client, bucket); err != nil {
		if _, ok := errors.AsType[*types.NoSuchBucket](err); ok {
			return nil
		}
		return err
	}
	_, err := client.DeleteBucket(ctx, &s3.DeleteBucketInput{Bucket: bucket})
	return wrap("delete bucket", err)
}

func empty(ctx context.Context, client *s3.Client, bucket *string) error {
	pages := s3.NewListObjectsV2Paginator(client, &s3.ListObjectsV2Input{Bucket: bucket})
	for pages.HasMorePages() {
		page, err := pages.NextPage(ctx)
		if err != nil {
			return wrap("list objects", err)
		}
		for _, object := range page.Contents {
			if _, err := client.DeleteObject(ctx, &s3.DeleteObjectInput{Bucket: bucket, Key: object.Key}); err != nil {
				return wrap("delete object", err)
			}
		}
	}
	uploads := s3.NewListMultipartUploadsPaginator(client, &s3.ListMultipartUploadsInput{Bucket: bucket})
	for uploads.HasMorePages() {
		page, err := uploads.NextPage(ctx)
		if err != nil {
			return wrap("list multipart uploads", err)
		}
		for _, upload := range page.Uploads {
			if _, err := client.AbortMultipartUpload(ctx, &s3.AbortMultipartUploadInput{Bucket: bucket, Key: upload.Key, UploadId: upload.UploadId}); err != nil {
				return wrap("abort multipart upload", err)
			}
		}
	}
	return nil
}

func wrap(action string, err error) error {
	if err == nil {
		return nil
	}
	return fmt.Errorf("%s: %w", action, err)
}
