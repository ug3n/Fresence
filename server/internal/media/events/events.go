package events

import mediav1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1"

const (
	SubjectMediaStored  = "events.media.media_stored"
	SubjectMediaDeleted = "events.media.media_deleted"
)

type (
	MediaStored  = mediav1.MediaStored
	MediaDeleted = mediav1.MediaDeleted
	Kind         = mediav1.Kind
)

const (
	KindUnspecified = mediav1.Kind_KIND_UNSPECIFIED
	KindPhoto       = mediav1.Kind_KIND_PHOTO
	KindClip        = mediav1.Kind_KIND_CLIP
	KindPicture     = mediav1.Kind_KIND_TILE_PICTURE
)
