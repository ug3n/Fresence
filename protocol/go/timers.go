package protocol

import "time"

const (
	MaxPhotoTTL   = 7 * 24 * time.Hour
	FeedMaxExpiry = 400 * 24 * time.Hour
)
