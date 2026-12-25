package smtc

import (
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

type playState int

const (
	stateGone playState = iota
	statePaused
	statePlaying
)

// Windows.Media.MediaPlaybackType; a session that reports none reads as unknown.
type mediaType int32

const (
	typeUnknown mediaType = iota
	typeMusic
	typeVideo
	typeImage
)

type snapshot struct {
	appID string
	state playState
	// The playback info and the media properties each carry a type, read apart.
	playbackType, propertiesType mediaType

	title, artist, album string

	start, end, position time.Duration
	updated              time.Time
}

func (s snapshot) wire() protocol.HelperMediaSession {
	w := protocol.HelperMediaSession{AppID: s.appID, Playing: s.state == statePlaying}
	if video := s.playbackType == typeVideo || s.propertiesType == typeVideo; video {
		w.Video = &video
	}
	// The title comes with the properties, so only their type can vouch for it.
	if music := s.propertiesType == typeMusic && (s.playbackType == typeMusic || s.playbackType == typeUnknown); music {
		w.Music = &music
	}
	w.Title, w.Artist, w.Album = nonEmpty(s.title), nonEmpty(s.artist), nonEmpty(s.album)
	if s.end > s.start {
		start, end, position := int(s.start.Milliseconds()), int(s.end.Milliseconds()), int(s.position.Milliseconds())
		w.StartMS, w.EndMS, w.PositionMS = &start, &end, &position
	}
	if !s.updated.IsZero() {
		updated := s.updated.UTC()
		w.UpdatedAt = &updated
	}
	return w
}

func nonEmpty(s string) *string {
	if s == "" {
		return nil
	}
	return &s
}

// Windows.Foundation.TimeSpan and DateTime count 100 ns ticks, DateTime from
// 1601-01-01 UTC.
const (
	tick                   = 100 * time.Nanosecond
	unixEpochAsWindowsTick = 116444736000000000
)

func fromTimeSpan(ticks int64) time.Duration {
	return time.Duration(ticks) * tick
}

func fromDateTime(universalTime int64) time.Time {
	if universalTime <= unixEpochAsWindowsTick {
		return time.Time{}
	}
	return time.Unix(0, (universalTime-unixEpochAsWindowsTick)*int64(tick)).UTC()
}
