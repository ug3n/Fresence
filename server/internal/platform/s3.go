package platform

import (
	"cmp"
	"errors"
	"fmt"
	"strconv"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/credentials"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/smithy-go/middleware"
)

var errS3NotSet = errors.New("FRESENCE_S3_ENDPOINT, FRESENCE_S3_BUCKET, FRESENCE_S3_ACCESS_KEY and FRESENCE_S3_SECRET_KEY are required")

// S3Config points at any S3-compatible bucket; Region only feeds request signing.
type S3Config struct {
	Endpoint  string
	Region    string
	Bucket    string
	AccessKey string
	SecretKey string
	PathStyle bool
	Limits    S3Limits
}

func withS3(c Config, getenv func(string) string) (Config, error) {
	c.S3 = S3Config{
		Endpoint:  getenv("FRESENCE_S3_ENDPOINT"),
		Region:    getenv("FRESENCE_S3_REGION"),
		Bucket:    getenv("FRESENCE_S3_BUCKET"),
		AccessKey: getenv("FRESENCE_S3_ACCESS_KEY"),
		SecretKey: getenv("FRESENCE_S3_SECRET_KEY"),
	}
	if v := getenv("FRESENCE_S3_PATH_STYLE"); v != "" {
		pathStyle, err := strconv.ParseBool(v)
		if err != nil {
			return c, fmt.Errorf("FRESENCE_S3_PATH_STYLE: %w", err)
		}
		c.S3.PathStyle = pathStyle
	}
	return withMediaQuota(c, getenv)
}

// S3 is the bucket every context that stores bytes shares.
type S3 struct {
	Client *s3.Client
	Bucket string
}

// NewS3 builds the client; it fails when the bucket settings are missing, so only a context that
// stores bytes needs them.
func NewS3(cfg Config) (*S3, error) {
	c := cfg.S3
	if c.Endpoint == "" || c.Bucket == "" || c.AccessKey == "" || c.SecretKey == "" {
		return nil, errS3NotSet
	}
	client := s3.New(s3.Options{
		BaseEndpoint: aws.String(c.Endpoint),
		Region:       cmp.Or(c.Region, "us-east-1"),
		Credentials:  credentials.NewStaticCredentialsProvider(c.AccessKey, c.SecretKey, ""),
		UsePathStyle: c.PathStyle,
		// Checksum trailers added by default in 2025 SDKs are rejected by older S3-compatible servers.
		RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
		ResponseChecksumValidation: aws.ResponseChecksumValidationWhenRequired,
		Retryer:                    bucketRetryer(),
		APIOptions:                 []func(*middleware.Stack) error{c.Limits.orDefaults().limitTries},
	})
	return &S3{Client: client, Bucket: c.Bucket}, nil
}
