package platformtest_test

import (
	"bytes"
	"io"
	"maps"
	"slices"
	"testing"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/aws-sdk-go-v2/service/s3/types"

	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func TestS3RoundTripAndIsolatedBuckets(t *testing.T) {
	t.Parallel()
	_, a := platformtest.S3(t)
	_, b := platformtest.S3(t)
	if a.Bucket == b.Bucket {
		t.Fatal("two tests share a bucket")
	}
	body := []byte("opaque bytes")
	if _, err := a.Client.PutObject(t.Context(), &s3.PutObjectInput{Bucket: &a.Bucket, Key: new("media/x"), Body: bytes.NewReader(body)}); err != nil {
		t.Fatal(err)
	}
	got, err := a.Client.GetObject(t.Context(), &s3.GetObjectInput{Bucket: &a.Bucket, Key: new("media/x")})
	if err != nil {
		t.Fatal(err)
	}
	defer got.Body.Close()
	read, err := io.ReadAll(got.Body)
	if err != nil || !bytes.Equal(read, body) {
		t.Fatalf("read back %q, %v; want %q", read, err, body)
	}
	if keys := platformtest.Keys(t, a, "media/"); !slices.Equal(keys, []string{"media/x"}) {
		t.Fatalf("keys of a: %v", keys)
	}
	if keys := platformtest.Keys(t, b, ""); len(keys) != 0 {
		t.Fatalf("keys of b: %v, want none", keys)
	}
}

func TestS3AcceptsTheLifecycleRulesOfTheDeploy(t *testing.T) {
	t.Parallel()
	_, b := platformtest.S3(t)
	rules := []types.LifecycleRule{
		{
			ID:                             new("abort-incomplete-uploads"),
			Status:                         types.ExpirationStatusEnabled,
			Filter:                         &types.LifecycleRuleFilter{Prefix: new("")},
			AbortIncompleteMultipartUpload: &types.AbortIncompleteMultipartUpload{DaysAfterInitiation: aws.Int32(1)},
		},
		{
			ID:         new("expire-media"),
			Status:     types.ExpirationStatusEnabled,
			Filter:     &types.LifecycleRuleFilter{Prefix: new("media/")},
			Expiration: &types.LifecycleExpiration{Days: aws.Int32(8)},
		},
		{
			ID:         new("expire-uploads"),
			Status:     types.ExpirationStatusEnabled,
			Filter:     &types.LifecycleRuleFilter{Prefix: new("uploads/")},
			Expiration: &types.LifecycleExpiration{Days: aws.Int32(8)},
		},
	}
	_, err := b.Client.PutBucketLifecycleConfiguration(t.Context(), &s3.PutBucketLifecycleConfigurationInput{
		Bucket:                 &b.Bucket,
		LifecycleConfiguration: &types.BucketLifecycleConfiguration{Rules: rules},
	})
	if err != nil {
		t.Fatal(err)
	}
	got, err := b.Client.GetBucketLifecycleConfiguration(t.Context(), &s3.GetBucketLifecycleConfigurationInput{Bucket: &b.Bucket})
	if err != nil {
		t.Fatal(err)
	}
	days := map[string]int32{}
	for _, r := range got.Rules {
		if r.Status != types.ExpirationStatusEnabled {
			t.Fatalf("rule %s is %s", aws.ToString(r.ID), r.Status)
		}
		switch {
		case r.AbortIncompleteMultipartUpload != nil:
			days["abort:"+aws.ToString(r.Filter.Prefix)] = aws.ToInt32(r.AbortIncompleteMultipartUpload.DaysAfterInitiation)
		case r.Expiration != nil:
			days["expire:"+aws.ToString(r.Filter.Prefix)] = aws.ToInt32(r.Expiration.Days)
		}
	}
	want := map[string]int32{"abort:": 1, "expire:media/": 8, "expire:uploads/": 8}
	if !maps.Equal(days, want) {
		t.Fatalf("rules read back as %v, want %v", days, want)
	}
}
