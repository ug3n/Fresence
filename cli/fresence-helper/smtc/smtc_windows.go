//go:build windows

package smtc

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"runtime"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"github.com/go-ole/go-ole"
	"github.com/saltosystems/winrt-go/windows/foundation"
	"github.com/saltosystems/winrt-go/windows/media/control"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	asyncPoll              = 10 * time.Millisecond
	roInitMultithreaded    = 1
	hresultFalse           = 1
	mediaPlaybackTypeVideo = 2
)

type (
	manager    = control.GlobalSystemMediaTransportControlsSessionManager
	session    = control.GlobalSystemMediaTransportControlsSession
	properties = control.GlobalSystemMediaTransportControlsSessionMediaProperties
)

var (
	errAsyncCanceled = errors.New("winrt async operation canceled")
	errNoResult      = errors.New("winrt async operation returned nothing")
)

type Sessions struct {
	log      *slog.Logger
	start    sync.Once
	requests chan request
	changes  chan struct{}
}

type request struct {
	ctx   context.Context
	read  func(ctx context.Context, w *worker) (any, error)
	reply chan<- result
}

type result struct {
	value any
	err   error
}

func New(log *slog.Logger) *Sessions {
	return &Sessions{log: log, requests: make(chan request), changes: make(chan struct{}, 1)}
}

// Changes signals once a session appears, goes away or changes its track or playback
// state. Sessions are watched from the first Snapshot on.
func (s *Sessions) Changes() <-chan struct{} {
	return s.changes
}

func (s *Sessions) changed() {
	select {
	case s.changes <- struct{}{}:
	default:
	}
}

func (s *Sessions) Snapshot(ctx context.Context) (sessions []protocol.HelperMediaSession, current *protocol.HelperMediaSession, err error) {
	v, err := s.do(ctx, func(ctx context.Context, w *worker) (any, error) {
		return w.snapshot(ctx)
	})
	if err != nil {
		return nil, nil, err
	}
	result := v.(protocol.HelperResult)
	return result.Sessions, result.Current, nil
}

func (s *Sessions) do(ctx context.Context, read func(ctx context.Context, w *worker) (any, error)) (any, error) {
	s.start.Do(func() { go s.serve() })

	reply := make(chan result, 1)
	select {
	case s.requests <- request{ctx: ctx, read: read, reply: reply}:
	case <-ctx.Done():
		return nil, ctx.Err()
	}
	select {
	case r := <-reply:
		return r.value, r.err
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// A WinRT call needs a thread that went through RoInitialize, and goroutines
// hop between threads, so one locked thread makes every call and never unlocks.
func (s *Sessions) serve() {
	runtime.LockOSThread()
	w := &worker{log: s.log, watch: newWatch(s.changed)}
	initErr := enterMTA()
	if initErr != nil {
		s.log.Warn("collect_media_unavailable", "error", initErr.Error())
	}
	for req := range s.requests {
		if initErr != nil {
			req.reply <- result{err: initErr}
			continue
		}
		req.reply <- w.handle(req)
	}
}

func enterMTA() error {
	err := ole.RoInitialize(roInitMultithreaded)
	var hr *ole.OleError
	if errors.As(err, &hr) && hr.Code() == hresultFalse {
		return nil
	}
	return err
}

type worker struct {
	log     *slog.Logger
	manager *manager
	watch   *watch
	lastErr string
}

func (w *worker) handle(req request) (res result) {
	if err := req.ctx.Err(); err != nil {
		return result{err: err}
	}
	defer func() {
		if r := recover(); r != nil {
			w.dropManager()
			err := fmt.Errorf("panic: %v", r)
			w.fail(err)
			res = result{err: err}
		}
	}()

	v, err := req.read(req.ctx, w)
	if err != nil {
		if req.ctx.Err() == nil {
			w.fail(err)
		}
		return result{err: err}
	}
	w.lastErr = ""
	return result{value: v}
}

func (w *worker) fail(err error) {
	reason := err.Error()
	if reason == w.lastErr {
		return
	}
	w.lastErr = reason
	w.log.Warn("collect_media_unavailable", "error", reason)
}

func (w *worker) snapshot(ctx context.Context) (protocol.HelperResult, error) {
	listed, err := w.sessions(ctx)
	if err != nil {
		return protocol.HelperResult{}, err
	}
	current, ok, err := w.current(ctx)
	if err != nil {
		return protocol.HelperResult{}, err
	}
	result := protocol.HelperResult{Sessions: make([]protocol.HelperMediaSession, 0, len(listed))}
	for _, s := range listed {
		result.Sessions = append(result.Sessions, s.wire())
	}
	if ok {
		wire := current.wire()
		result.Current = &wire
	}
	return result, nil
}

func (w *worker) sessions(ctx context.Context) ([]snapshot, error) {
	mgr, err := w.sessionManager(ctx)
	if err != nil {
		return nil, err
	}
	list, err := mgr.GetSessions()
	if err != nil {
		w.dropManager()
		return nil, err
	}
	defer list.Release()

	count, err := list.GetSize()
	if err != nil {
		return nil, err
	}
	var listed []snapshot
	seen := map[uintptr]bool{}
	defer w.watch.keepOnly(seen)
	for i := range count {
		p, err := list.GetAt(i)
		if err != nil || p == nil {
			continue
		}
		s := (*session)(p)
		if err := w.watch.session(s, seen); err != nil {
			w.fail(fmt.Errorf("watch session: %w", err))
		}
		snap := playback(s)
		if snap.state != stateGone {
			readErr := readProperties(ctx, s, &snap)
			if readErr == nil {
				listed = append(listed, snap)
			} else if snap.state == statePlaying || ctx.Err() != nil {
				err = readErr
			}
		}
		s.Release()
		if err != nil {
			return nil, err
		}
	}
	return listed, nil
}

func (w *worker) current(ctx context.Context) (snapshot, bool, error) {
	mgr, err := w.sessionManager(ctx)
	if err != nil {
		return snapshot{}, false, err
	}
	current, err := mgr.GetCurrentSession()
	if err != nil || current == nil {
		return snapshot{}, false, nil
	}
	defer current.Release()
	snap := playback(current)
	if snap.state == stateGone {
		return snapshot{}, false, nil
	}
	if err := readProperties(ctx, current, &snap); err != nil {
		return snapshot{}, false, err
	}
	return snap, true, nil
}

// RequestAsync hands back a new manager each time and leaks its activation
// factory in winrt-go, so the manager is kept until a call on it fails.
func (w *worker) sessionManager(ctx context.Context) (*manager, error) {
	if w.manager != nil {
		return w.manager, nil
	}
	op, err := control.GlobalSystemMediaTransportControlsSessionManagerRequestAsync()
	if err != nil {
		return nil, err
	}
	defer op.Release()
	p, err := await(ctx, op)
	if err != nil {
		return nil, err
	}
	w.manager = (*manager)(p)
	if err := w.watch.manager(w.manager); err != nil {
		w.fail(fmt.Errorf("watch sessions: %w", err))
	}
	return w.manager, nil
}

func (w *worker) dropManager() {
	if w.manager != nil {
		w.watch.dropManager(w.manager)
		w.manager.Release()
		w.manager = nil
	}
}

func playback(s *session) snapshot {
	var snap snapshot
	snap.appID, _ = s.GetSourceAppUserModelId()

	info, err := s.GetPlaybackInfo()
	if err != nil || info == nil {
		return snap
	}
	defer info.Release()
	if status, err := info.GetPlaybackStatus(); err == nil {
		snap.state = stateOf(status)
	}
	if kind, err := info.GetPlaybackType(); err == nil {
		snap.video = isVideo(kind)
	}
	return snap
}

func stateOf(status control.GlobalSystemMediaTransportControlsSessionPlaybackStatus) playState {
	switch status {
	case control.GlobalSystemMediaTransportControlsSessionPlaybackStatusPlaying:
		return statePlaying
	case control.GlobalSystemMediaTransportControlsSessionPlaybackStatusPaused,
		control.GlobalSystemMediaTransportControlsSessionPlaybackStatusOpened,
		control.GlobalSystemMediaTransportControlsSessionPlaybackStatusChanging:
		return statePaused
	default:
		return stateGone
	}
}

func isVideo(kind *foundation.IReference) bool {
	if kind == nil {
		return false
	}
	defer kind.Release()
	v, err := referenceInt32(kind)
	return err == nil && v == mediaPlaybackTypeVideo
}

// winrt-go's IReference.GetValue writes into a pointer-sized slot; an enum
// reference holds 4 bytes, so the vtable is called with a slot of that size.
func referenceInt32(ref *foundation.IReference) (int32, error) {
	var out int32
	hr, _, _ := syscall.SyscallN(
		ref.VTable().GetValue,
		uintptr(unsafe.Pointer(ref)),
		uintptr(unsafe.Pointer(&out)),
	)
	if hr != 0 {
		return 0, ole.NewError(hr)
	}
	return out, nil
}

func readProperties(ctx context.Context, s *session, snap *snapshot) error {
	op, err := s.TryGetMediaPropertiesAsync()
	if err != nil {
		return err
	}
	defer op.Release()
	p, err := await(ctx, op)
	if err != nil {
		return err
	}
	props := (*properties)(p)
	defer props.Release()

	snap.title, _ = props.GetTitle()
	snap.artist, _ = props.GetArtist()
	snap.album, _ = props.GetAlbumTitle()
	if kind, err := props.GetPlaybackType(); err == nil && isVideo(kind) {
		snap.video = true
	}
	readTimeline(s, snap)
	return nil
}

func readTimeline(s *session, snap *snapshot) {
	tl, err := s.GetTimelineProperties()
	if err != nil || tl == nil {
		return
	}
	defer tl.Release()
	start, err1 := tl.GetStartTime()
	end, err2 := tl.GetEndTime()
	position, err3 := tl.GetPosition()
	updated, err4 := tl.GetLastUpdatedTime()
	if err := errors.Join(err1, err2, err3, err4); err != nil {
		return
	}
	snap.start = fromTimeSpan(start.Duration)
	snap.end = fromTimeSpan(end.Duration)
	snap.position = fromTimeSpan(position.Duration)
	snap.updated = fromDateTime(updated.UniversalTime)
}

// Polled rather than given a Completed handler, which WinRT calls on a thread-pool
// thread: this way every call stays on the worker thread.
func await(ctx context.Context, op *foundation.IAsyncOperation) (unsafe.Pointer, error) {
	itf, err := op.QueryInterface(ole.NewGUID(foundation.GUIDIAsyncInfo))
	if err != nil {
		return nil, err
	}
	info := (*foundation.IAsyncInfo)(unsafe.Pointer(itf))
	defer info.Release()

	poll := time.NewTicker(asyncPoll)
	defer poll.Stop()
	for {
		status, err := info.GetStatus()
		if err != nil {
			return nil, err
		}
		switch status {
		case foundation.AsyncStatusCompleted, foundation.AsyncStatusError:
			p, err := op.GetResults()
			if err == nil && p == nil {
				err = errNoResult
			}
			return p, err
		case foundation.AsyncStatusCanceled:
			return nil, errAsyncCanceled
		}
		select {
		case <-ctx.Done():
			_ = info.Cancel()
			return nil, ctx.Err()
		case <-poll.C:
		}
	}
}
