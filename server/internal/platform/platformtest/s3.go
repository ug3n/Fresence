package platformtest

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"
	"github.com/aws/smithy-go"
	"github.com/moby/moby/api/types/container"
	"github.com/testcontainers/testcontainers-go"
	tclog "github.com/testcontainers/testcontainers-go/log"
	"github.com/testcontainers/testcontainers-go/wait"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	garageImage         = "dxflrs/garage:v2.5.0"
	garageContainerName = "fresence-test-garage"
	garageAccessKey     = "GKfresencetest000000000000"
	garageSecretKey     = "fresence-test-secret-0000000000000000000000000000000000" //nolint:gosec // G101: a throwaway credential of a test container
	garageConfig        = `metadata_dir = "/tmp/meta"
data_dir = "/tmp/data"
db_engine = "sqlite"
replication_factor = 1
rpc_bind_addr = "127.0.0.1:3901"
rpc_secret = "0000000000000000000000000000000000000000000000000000000000000000"

[s3_api]
s3_region = "us-east-1"
api_bind_addr = "[::]:3900"

[admin]
api_bind_addr = "[::]:3903"
`
)

var (
	garageOnce     sync.Once
	garageEndpoint string
	garageErr      error
)

// S3 returns the settings of a fresh bucket in a Garage container shared by every test and kept between
// runs (`docker rm -f fresence-test-garage` resets it). The bucket is emptied and removed when the test ends.
func S3(t *testing.T) (platform.S3Config, *platform.S3) {
	t.Helper()
	garageOnce.Do(func() { garageEndpoint, garageErr = startGarage(context.WithoutCancel(t.Context())) })
	if garageErr != nil {
		t.Fatal(garageErr)
	}
	cfg := platform.S3Config{
		Endpoint:  garageEndpoint,
		Bucket:    "test-" + strings.ToLower(rand.Text()[:16]),
		AccessKey: garageAccessKey,
		SecretKey: garageSecretKey,
		PathStyle: true,
	}
	// The harness's own calls wait out a machine under load; the app under test keeps the limits of cfg.
	own := cfg
	own.Limits.Call = time.Minute
	bucket, err := platform.NewS3(platform.Config{S3: own})
	if err != nil {
		t.Fatal(err)
	}
	_, err = bucket.Client.CreateBucket(t.Context(), &s3.CreateBucketInput{Bucket: &cfg.Bucket})
	// The name is random, so a bucket that is there already is the one of a try whose answer was lost.
	if _, ownRetry := errors.AsType[*types.BucketAlreadyOwnedByYou](err); err != nil && !ownRetry {
		t.Fatalf("platformtest: create bucket: %v", err)
	}
	t.Cleanup(func() { removeBucket(context.WithoutCancel(t.Context()), t, bucket) })
	return cfg, bucket
}

// startGarage runs a single-node Garage: --single-node assigns the layout and --default-bucket creates the
// access key from the environment, so a kept container has nothing to bootstrap twice.
func startGarage(ctx context.Context) (string, error) {
	prepareContainers()
	c, err := testcontainers.GenericContainer(ctx, testcontainers.GenericContainerRequest{
		Name:               garageContainerName,
		Image:              garageImage,
		ExposedPorts:       []string{"3900/tcp", "3903/tcp"},
		HostConfigModifier: loopbackOnly("3900/tcp", "3903/tcp"),
		Env: map[string]string{
			"GARAGE_DEFAULT_ACCESS_KEY": garageAccessKey,
			"GARAGE_DEFAULT_SECRET_KEY": garageSecretKey,
			"GARAGE_DEFAULT_BUCKET":     "default",
		},
		Files:      []testcontainers.ContainerFile{{Reader: strings.NewReader(garageConfig), ContainerFilePath: "/etc/garage.toml", FileMode: 0o644}},
		Cmd:        []string{"/garage", "server", "--single-node", "--default-bucket"},
		Tmpfs:      map[string]string{"/tmp": "rw"},
		WaitingFor: wait.ForHTTP("/health").WithPort("3903/tcp"),
		ConfigModifier: func(cfg *container.Config) {
			delete(cfg.Labels, "org.testcontainers.sessionId")
			delete(cfg.Labels, "org.testcontainers.reap")
		},
		Started: true,
		Logger:  tclog.NewNoopLogger(),
		Reuse:   true,
	})
	if err != nil {
		return "", fmt.Errorf("platformtest: S3 tests need docker: %w", err)
	}
	host, err := c.Host(ctx)
	if err != nil {
		return "", fmt.Errorf("platformtest: garage host: %w", err)
	}
	port, err := c.MappedPort(ctx, "3900/tcp")
	if err != nil {
		return "", fmt.Errorf("platformtest: garage port: %w", err)
	}
	return "http://" + net.JoinHostPort(host, port.Port()), nil
}

func removeBucket(ctx context.Context, t *testing.T, bucket *platform.S3) {
	t.Helper()
	pages := s3.NewListObjectsV2Paginator(bucket.Client, &s3.ListObjectsV2Input{Bucket: &bucket.Bucket})
	for pages.HasMorePages() {
		page, err := pages.NextPage(ctx)
		if err != nil {
			t.Errorf("platformtest: list bucket: %v", err)
			return
		}
		for _, o := range page.Contents {
			if _, err := bucket.Client.DeleteObject(ctx, &s3.DeleteObjectInput{Bucket: &bucket.Bucket, Key: o.Key}); err != nil {
				t.Errorf("platformtest: delete %s: %v", aws.ToString(o.Key), err)
			}
		}
	}
	uploads, err := bucket.Client.ListMultipartUploads(ctx, &s3.ListMultipartUploadsInput{Bucket: &bucket.Bucket})
	if err == nil {
		for _, u := range uploads.Uploads {
			_, _ = bucket.Client.AbortMultipartUpload(ctx, &s3.AbortMultipartUploadInput{Bucket: &bucket.Bucket, Key: u.Key, UploadId: u.UploadId})
		}
	}
	_, err = bucket.Client.DeleteBucket(ctx, &s3.DeleteBucketInput{Bucket: &bucket.Bucket})
	if gone, ok := errors.AsType[smithy.APIError](err); err != nil && (!ok || gone.ErrorCode() != "NoSuchBucket") {
		t.Errorf("platformtest: delete bucket: %v", err)
	}
}

// Keys lists the object keys of a bucket under a prefix.
func Keys(t *testing.T, bucket *platform.S3, prefix string) []string {
	t.Helper()
	var keys []string
	pages := s3.NewListObjectsV2Paginator(bucket.Client, &s3.ListObjectsV2Input{Bucket: &bucket.Bucket, Prefix: &prefix})
	for pages.HasMorePages() {
		page, err := pages.NextPage(t.Context())
		if err != nil {
			t.Fatal(err)
		}
		for _, o := range page.Contents {
			keys = append(keys, aws.ToString(o.Key))
		}
	}
	return keys
}
