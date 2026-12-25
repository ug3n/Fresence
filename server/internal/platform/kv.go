package platform

import (
	"context"
	"fmt"
	"time"

	"github.com/nats-io/nats.go"
	"github.com/nats-io/nats.go/jetstream"
)

const (
	BucketPresence = "presence"

	PresenceTTL = time.Minute
)

func (b *Bus) provisionKV(ctx context.Context) error {
	for _, cfg := range []jetstream.KeyValueConfig{
		{Bucket: BucketPresence, History: 1, Storage: jetstream.FileStorage, TTL: PresenceTTL},
	} {
		if _, err := b.js.CreateOrUpdateKeyValue(ctx, cfg); err != nil {
			return fmt.Errorf("kv bucket %s: %w", cfg.Bucket, err)
		}
	}
	return nil
}

// KeyValue opens a bucket created at start.
func (b *Bus) KeyValue(ctx context.Context, bucket string) (jetstream.KeyValue, error) {
	kv, err := b.js.KeyValue(ctx, bucket)
	if err != nil {
		return nil, fmt.Errorf("kv bucket %s: %w", bucket, err)
	}
	return kv, nil
}

// Conn is the core NATS connection, for subjects outside JetStream.
func (b *Bus) Conn() *nats.Conn { return b.conn }
