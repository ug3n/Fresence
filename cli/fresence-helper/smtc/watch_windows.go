//go:build windows

package smtc

import (
	"unsafe"

	"github.com/go-ole/go-ole"
	winrt "github.com/saltosystems/winrt-go"
	"github.com/saltosystems/winrt-go/windows/foundation"
	"github.com/saltosystems/winrt-go/windows/media/control"
)

// WinRT invokes the handlers on a thread-pool thread, so they only signal and every
// subscription change stays on the worker thread.
type watch struct {
	sessionsChanged, currentChanged    *foundation.TypedEventHandler
	propertiesChanged, playbackChanged *foundation.TypedEventHandler
	sessionsToken, currentToken        foundation.EventRegistrationToken
	sessions                           map[uintptr]watchedSession
}

type watchedSession struct {
	session                        *session
	propertiesToken, playbackToken foundation.EventRegistrationToken
}

func newWatch(changed func()) *watch {
	handler := func(sender, args string) *foundation.TypedEventHandler {
		iid := winrt.ParameterizedInstanceGUID(foundation.GUIDTypedEventHandler, sender, args)
		return foundation.NewTypedEventHandler(ole.NewGUID(iid), func(*foundation.TypedEventHandler, unsafe.Pointer, unsafe.Pointer) { changed() })
	}
	return &watch{
		sessionsChanged:   handler(control.SignatureGlobalSystemMediaTransportControlsSessionManager, control.SignatureSessionsChangedEventArgs),
		currentChanged:    handler(control.SignatureGlobalSystemMediaTransportControlsSessionManager, control.SignatureCurrentSessionChangedEventArgs),
		propertiesChanged: handler(control.SignatureGlobalSystemMediaTransportControlsSession, control.SignatureMediaPropertiesChangedEventArgs),
		playbackChanged:   handler(control.SignatureGlobalSystemMediaTransportControlsSession, control.SignaturePlaybackInfoChangedEventArgs),
		sessions:          map[uintptr]watchedSession{},
	}
}

func (w *watch) manager(mgr *manager) error {
	var err error
	if w.sessionsToken, err = mgr.AddSessionsChanged(w.sessionsChanged); err != nil {
		return err
	}
	w.currentToken, err = mgr.AddCurrentSessionChanged(w.currentChanged)
	return err
}

func (w *watch) dropManager(mgr *manager) {
	_ = mgr.RemoveSessionsChanged(w.sessionsToken)
	_ = mgr.RemoveCurrentSessionChanged(w.currentToken)
	w.keepOnly(nil)
}

// A new session gets handlers, a session missing from seen loses them. Sessions are
// keyed by their IUnknown, the one pointer COM keeps the same for an object.
func (w *watch) session(s *session, seen map[uintptr]bool) error {
	id, err := identity(s)
	if err != nil {
		return err
	}
	seen[id] = true
	if _, ok := w.sessions[id]; ok {
		return nil
	}
	watched := watchedSession{session: s}
	if watched.propertiesToken, err = s.AddMediaPropertiesChanged(w.propertiesChanged); err != nil {
		return err
	}
	if watched.playbackToken, err = s.AddPlaybackInfoChanged(w.playbackChanged); err != nil {
		_ = s.RemoveMediaPropertiesChanged(watched.propertiesToken)
		return err
	}
	s.AddRef()
	w.sessions[id] = watched
	return nil
}

func (w *watch) keepOnly(seen map[uintptr]bool) {
	for id, watched := range w.sessions {
		if seen[id] {
			continue
		}
		_ = watched.session.RemoveMediaPropertiesChanged(watched.propertiesToken)
		_ = watched.session.RemovePlaybackInfoChanged(watched.playbackToken)
		watched.session.Release()
		delete(w.sessions, id)
	}
}

func identity(s *session) (uintptr, error) {
	unknown, err := s.QueryInterface(ole.IID_IUnknown)
	if err != nil {
		return 0, err
	}
	defer unknown.Release()
	return uintptr(unsafe.Pointer(unknown)), nil
}
