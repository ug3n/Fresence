package application

import (
	"context"
	"errors"
	"fmt"
	"sync"
	"time"

	"go.opentelemetry.io/otel/trace"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type itemKind int

const (
	itemGroupLog itemKind = iota
	itemChain
	itemPresence
	itemMembership
	itemJoinRequest
	itemWelcome
)

// item is what a live notice becomes in a stream's queue; the stream's own goroutine sends it.
type item struct {
	kind    itemKind
	room    []byte
	account []byte
	seq     uint64
	msg     *deliveryv1.SubscribeResponse
	member  bool
	trace   trace.SpanContext

	committed time.Time
}

func committedOf(ctx context.Context) time.Time {
	t, _ := platform.CommittedAt(ctx)
	return t
}

func (it item) lagKind() string {
	switch it.kind {
	case itemGroupLog:
		return lagGroupLog
	case itemChain:
		return lagChain
	case itemMembership:
		return lagMembership
	case itemPresence, itemJoinRequest, itemWelcome:
		return ""
	}
	return ""
}

// Stream is one live Subscribe call on this replica.
type Stream struct {
	id      uint64
	hub     *Hub
	Account []byte
	Device  []byte
	queue   *queue
	heard   chan struct{}

	closeOnce   sync.Once
	closed      chan struct{}
	err         error
	accountGone bool

	mu    sync.Mutex
	rooms map[string]bool
}

func (s *Stream) push(it item) {
	if !s.queue.put(it) {
		s.fail(ErrSlowConsumer)
	}
}

func (s *Stream) hear() {
	select {
	case s.heard <- struct{}{}:
	default:
	}
}

func (s *Stream) fail(err error) { s.end(err, false) }

// end closes the stream with err; accountGone marks that the account itself is closed or erased.
func (s *Stream) end(err error, accountGone bool) {
	s.closeOnce.Do(func() {
		s.err = err
		s.accountGone = accountGone
		close(s.closed)
	})
}

// accessLost reports whether the stream ended because its device or account lost access.
func (s *Stream) accessLost() bool {
	select {
	case <-s.closed:
		return errors.Is(s.err, ErrAccessRevoked)
	default:
		return false
	}
}

func (s *Stream) accountClosed() bool {
	select {
	case <-s.closed:
		return s.accountGone
	default:
		return false
	}
}

func (s *Stream) hasRoom(room []byte) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.rooms[string(room)]
}

// addRooms subscribes the rooms in one round trip to the bus. Their notices are queued on the stream once it
// returns; one before that may be lost, so the caller reports the state of a room only afterwards.
func (s *Stream) addRooms(rooms ...[]byte) error {
	added := false
	for _, room := range rooms {
		if s.hasRoom(room) {
			continue
		}
		if err := s.hub.acquireRoom(room); err != nil {
			return err
		}
		s.mu.Lock()
		s.rooms[string(room)] = true
		s.mu.Unlock()
		s.hub.mu.Lock()
		s.hub.indexIn(s.hub.byRoom, string(room), s)
		s.hub.mu.Unlock()
		added = true
	}
	if !added {
		return nil
	}
	if err := s.hub.wire.Flush(); err != nil {
		return fmt.Errorf("start the room notices: %w", err)
	}
	return nil
}

func (s *Stream) dropRoom(room []byte) {
	s.mu.Lock()
	had := s.rooms[string(room)]
	delete(s.rooms, string(room))
	s.mu.Unlock()
	if !had {
		return
	}
	s.hub.mu.Lock()
	s.hub.indexOut(s.hub.byRoom, string(room), s)
	s.hub.mu.Unlock()
	s.hub.releaseRoom(room)
}
