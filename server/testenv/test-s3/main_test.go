package main

import (
	"bytes"
	"context"
	"errors"
	"os"
	"os/exec"
	"strings"
	"testing"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/credentials"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"
)

func TestDropPopulatedBucket(t *testing.T) { //nolint:paralleltest // run reads the S3 settings from t.Setenv
	cmd := exec.CommandContext(t.Context(), "../test-env")
	cmd.Stderr = os.Stderr
	out, err := cmd.Output()
	if err != nil {
		t.Fatal(err)
	}
	settings := make(map[string]string)
	for line := range strings.Lines(string(out)) {
		key, value, ok := strings.Cut(strings.TrimSpace(line), "=")
		if ok {
			settings[key] = value
		}
	}
	t.Cleanup(func() {
		if out, err := exec.CommandContext(context.WithoutCancel(t.Context()), "../test-env", "drop", settings["FRESENCE_TEST_ENV_ID"]).CombinedOutput(); err != nil {
			t.Errorf("drop environment: %v: %s", err, out)
		}
	})
	for _, key := range []string{"FRESENCE_S3_ENDPOINT", "FRESENCE_S3_ACCESS_KEY", "FRESENCE_S3_SECRET_KEY"} {
		t.Setenv(key, settings[key])
	}
	client := s3.New(s3.Options{
		BaseEndpoint:               aws.String(settings["FRESENCE_S3_ENDPOINT"]),
		Region:                     "us-east-1",
		Credentials:                credentials.NewStaticCredentialsProvider(settings["FRESENCE_S3_ACCESS_KEY"], settings["FRESENCE_S3_SECRET_KEY"], ""),
		UsePathStyle:               true,
		RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
	})
	bucket := settings["FRESENCE_S3_BUCKET"]
	if _, err := client.PutObject(t.Context(), &s3.PutObjectInput{Bucket: &bucket, Key: aws.String("media/object"), Body: bytes.NewReader([]byte("test"))}); err != nil {
		t.Fatal(err)
	}
	if _, err := client.CreateMultipartUpload(t.Context(), &s3.CreateMultipartUploadInput{Bucket: &bucket, Key: aws.String("uploads/incomplete")}); err != nil {
		t.Fatal(err)
	}
	if err := run(t.Context(), []string{"drop", bucket}); err != nil {
		t.Fatal(err)
	}
	_, err = client.ListObjectsV2(t.Context(), &s3.ListObjectsV2Input{Bucket: &bucket})
	if _, ok := errors.AsType[*types.NoSuchBucket](err); !ok {
		t.Fatalf("list deleted bucket: %v; want NoSuchBucket", err)
	}
	if err := run(t.Context(), []string{"drop", bucket}); err != nil {
		t.Fatalf("drop twice: %v", err)
	}
}
