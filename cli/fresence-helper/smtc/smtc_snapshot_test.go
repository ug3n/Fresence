package smtc

import (
	"testing"
	"time"
)

func TestFromDateTime(t *testing.T) {
	want := time.Date(2026, 9, 28, 12, 30, 0, 500_000_000, time.UTC)
	ticks := want.UnixNano()/100 + unixEpochAsWindowsTick
	if got := fromDateTime(ticks); !got.Equal(want) {
		t.Fatalf("fromDateTime = %v, want %v", got, want)
	}
	if got := fromDateTime(0); !got.IsZero() {
		t.Fatalf("fromDateTime(0) = %v, want zero: an unset time is not 1601", got)
	}
}

func TestFromTimeSpan(t *testing.T) {
	if got := fromTimeSpan(12_345_670_000); got != 1234567*time.Millisecond {
		t.Fatalf("fromTimeSpan = %v, want 20m34.567s", got)
	}
}

func TestWireOfAPlayingTrack(t *testing.T) {
	updated := time.Date(2026, 9, 28, 12, 0, 0, 0, time.FixedZone("MSK", 3*3600))
	w := snapshot{
		appID:    "Spotify.exe",
		state:    statePlaying,
		title:    "Song",
		artist:   "Band",
		album:    "Record",
		start:    10 * time.Second,
		end:      200 * time.Second,
		position: 42 * time.Second,
		updated:  updated,
	}.wire()
	if w.AppID != "Spotify.exe" || !w.Playing || w.Video != nil {
		t.Fatalf("wire = %+v, want a playing audio session of Spotify.exe", w)
	}
	if w.Title == nil || *w.Title != "Song" || w.Artist == nil || *w.Artist != "Band" || w.Album == nil || *w.Album != "Record" {
		t.Fatalf("wire = %+v, want Song / Band / Record", w)
	}
	if w.StartMS == nil || *w.StartMS != 10_000 || w.EndMS == nil || *w.EndMS != 200_000 || w.PositionMS == nil || *w.PositionMS != 42_000 {
		t.Fatalf("timeline = %v/%v/%v, want 10000/200000/42000", w.StartMS, w.EndMS, w.PositionMS)
	}
	if w.UpdatedAt == nil || !w.UpdatedAt.Equal(updated) || w.UpdatedAt.Location() != time.UTC {
		t.Fatalf("updated_at = %v, want the timeline's LastUpdatedTime in UTC", w.UpdatedAt)
	}
}

func TestWireOfAPausedVideoWithoutTimeline(t *testing.T) {
	w := snapshot{appID: "Chrome", state: statePaused, propertiesType: typeVideo}.wire()
	if w.Playing || w.Video == nil || !*w.Video {
		t.Fatalf("wire = %+v, want a paused video", w)
	}
	if w.Title != nil || w.StartMS != nil || w.EndMS != nil || w.PositionMS != nil || w.UpdatedAt != nil {
		t.Fatalf("wire = %+v, want no text or timeline fields", w)
	}
}

func TestOnlyAPositiveMusicTypeReadsAsMusic(t *testing.T) {
	for _, c := range []struct {
		playback, properties mediaType
		music                bool
	}{
		{typeMusic, typeMusic, true},
		{typeUnknown, typeMusic, true},
		{typeUnknown, typeUnknown, false},
		{typeMusic, typeUnknown, false},
		{typeMusic, typeVideo, false},
		{typeVideo, typeMusic, false},
		{typeImage, typeMusic, false},
		{typeMusic, typeImage, false},
	} {
		w := snapshot{playbackType: c.playback, propertiesType: c.properties}.wire()
		if got := w.Music != nil && *w.Music; got != c.music {
			t.Errorf("playback type %d, properties type %d: music = %v, want %v", c.playback, c.properties, got, c.music)
		}
	}
}
