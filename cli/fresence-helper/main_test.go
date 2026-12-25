package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"io"
	"testing"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const replyTimeout = 5 * time.Second

type fakeSources struct {
	icons      chan bool
	appsErr    error
	block      chan struct{}
	mediaStuck chan struct{}
	changes    chan struct{}
}

func (f *fakeSources) MediaSessions(ctx context.Context) (protocol.HelperResult, error) {
	if f.mediaStuck != nil {
		f.mediaStuck <- struct{}{}
		<-ctx.Done()
		return protocol.HelperResult{}, ctx.Err()
	}
	title := "Song"
	return protocol.HelperResult{Sessions: []protocol.HelperMediaSession{{AppID: "Spotify.exe", Playing: true, Title: &title}}}, nil
}

func (f *fakeSources) MediaChanges() <-chan struct{} {
	return f.changes
}

func (f *fakeSources) InstalledApps(ctx context.Context, icons bool) ([]protocol.HelperApp, error) {
	if f.icons != nil {
		f.icons <- icons
	}
	if f.block != nil {
		<-f.block
	}
	if f.appsErr != nil {
		return nil, f.appsErr
	}
	return []protocol.HelperApp{{ID: "Firefox", Label: "Firefox"}}, nil
}

type session struct {
	t       *testing.T
	in      io.WriteCloser
	replies chan protocol.HelperReply
	events  chan protocol.HelperEvent
	done    chan error
}

func start(t *testing.T, src sources) *session {
	t.Helper()
	inR, inW := io.Pipe()
	outR, outW := io.Pipe()
	s := &session{t: t, in: inW, replies: make(chan protocol.HelperReply, 16), events: make(chan protocol.HelperEvent, 16), done: make(chan error, 1)}
	go func() {
		s.done <- serve(t.Context(), src, inR, outW)
		_ = outW.Close()
	}()
	go func() {
		scanner := bufio.NewScanner(outR)
		for scanner.Scan() {
			var event protocol.HelperEvent
			if json.Unmarshal(scanner.Bytes(), &event) == nil && event.Event != "" {
				s.events <- event
				continue
			}
			var reply protocol.HelperReply
			if err := json.Unmarshal(scanner.Bytes(), &reply); err != nil {
				t.Errorf("stdout line %q is not a reply: %v", scanner.Text(), err)
				return
			}
			s.replies <- reply
		}
		close(s.replies)
	}()
	return s
}

func (s *session) send(line string) {
	s.t.Helper()
	if _, err := io.WriteString(s.in, line+"\n"); err != nil {
		s.t.Fatal(err)
	}
}

func (s *session) next() protocol.HelperReply {
	s.t.Helper()
	select {
	case reply, ok := <-s.replies:
		if !ok {
			s.t.Fatal("stdout closed before a reply")
		}
		return reply
	case <-time.After(replyTimeout):
		s.t.Fatal("no reply")
		return protocol.HelperReply{}
	}
}

func TestMediaSessionsReply(t *testing.T) {
	s := start(t, &fakeSources{})
	s.send(`{"id":7,"method":"MediaSessions"}`)

	reply := s.next()
	if reply.ID != 7 || reply.Error != nil || reply.Result == nil || len(reply.Result.Sessions) != 1 {
		t.Fatalf("reply = %+v, want the one playing session", reply)
	}
	if got := reply.Result.Sessions[0]; got.AppID != "Spotify.exe" || !got.Playing || *got.Title != "Song" {
		t.Fatalf("session = %+v", got)
	}
}

func TestAMediaChangeIsWrittenAsAnEvent(t *testing.T) {
	src := &fakeSources{changes: make(chan struct{}, 1)}
	s := start(t, src)
	src.changes <- struct{}{}

	select {
	case event := <-s.events:
		if event.Event != protocol.HelperEventEventMediaChanged {
			t.Fatalf("event = %+v, want MediaChanged", event)
		}
	case <-time.After(replyTimeout):
		t.Fatal("no event")
	}
}

func TestInstalledAppsAsksForIconsOnlyWhenTold(t *testing.T) {
	src := &fakeSources{icons: make(chan bool, 2)}
	s := start(t, src)

	s.send(`{"id":1,"method":"InstalledApps"}`)
	if reply := s.next(); reply.ID != 1 || reply.Result == nil || len(reply.Result.Apps) != 1 {
		t.Fatalf("reply = %+v, want one app", reply)
	}
	s.send(`{"id":2,"method":"InstalledApps","params":{"icons":true}}`)
	s.next()

	if first, second := <-src.icons, <-src.icons; first || !second {
		t.Fatalf("icons = %v, %v; want false without params, true with icons", first, second)
	}
}

func TestAFailureRepliesWithItsID(t *testing.T) {
	s := start(t, &fakeSources{appsErr: errors.New("start menu is gone")})
	s.send(`{"id":3,"method":"InstalledApps"}`)

	reply := s.next()
	if reply.ID != 3 || reply.Result != nil || reply.Error == nil || reply.Error.Name != protocol.LocalErrorNameFailed {
		t.Fatalf("reply = %+v, want Failed", reply)
	}
}

func TestAnUnknownMethodIsInvalid(t *testing.T) {
	s := start(t, &fakeSources{})
	s.send(`not json`)
	s.send(`{"id":4,"method":"Collect"}`)

	reply := s.next()
	if reply.ID != 4 || reply.Error == nil || reply.Error.Name != protocol.LocalErrorNameInvalid {
		t.Fatalf("reply = %+v, want Invalid for the request after the broken line", reply)
	}
}

func TestASlowRequestDoesNotHoldBackMedia(t *testing.T) {
	src := &fakeSources{block: make(chan struct{})}
	s := start(t, src)
	s.send(`{"id":1,"method":"InstalledApps","params":{"icons":true}}`)
	s.send(`{"id":2,"method":"MediaSessions"}`)

	if reply := s.next(); reply.ID != 2 {
		t.Fatalf("first reply = %+v, want media while the apps are still read", reply)
	}
	close(src.block)
	if reply := s.next(); reply.ID != 1 {
		t.Fatalf("second reply = %+v, want the apps", reply)
	}
}

func TestEOFEndsTheHelper(t *testing.T) {
	s := start(t, &fakeSources{})
	_ = s.in.Close()
	select {
	case err := <-s.done:
		if err != nil {
			t.Fatalf("serve = %v, want nil on EOF", err)
		}
	case <-time.After(replyTimeout):
		t.Fatal("serve did not return after stdin EOF")
	}
}

func TestAStuckMediaRequestFailsWithinItsTimeout(t *testing.T) {
	s := start(t, &fakeSources{mediaStuck: make(chan struct{}, 1)})
	s.send(`{"id":5,"method":"MediaSessions"}`)

	reply := s.next()
	if reply.ID != 5 || reply.Result != nil || reply.Error == nil || reply.Error.Name != protocol.LocalErrorNameFailed {
		t.Fatalf("reply = %+v, want Failed once the media timeout runs out", reply)
	}
}

func TestEOFCancelsAStuckRequestAndEndsTheHelper(t *testing.T) {
	src := &fakeSources{mediaStuck: make(chan struct{}, 1)}
	s := start(t, src)
	s.send(`{"id":6,"method":"MediaSessions"}`)
	<-src.mediaStuck
	_ = s.in.Close()

	select {
	case err := <-s.done:
		if err != nil {
			t.Fatalf("serve = %v, want nil on EOF", err)
		}
	case <-time.After(mediaSessionsTimeout / 2):
		t.Fatal("serve waited for the stuck request instead of cancelling it on stdin EOF")
	}
}
