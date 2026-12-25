//go:build !windows

package main

import (
	"context"
	"errors"
	"log/slog"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

var errNotWindows = errors.New("fresence-helper serves Windows APIs only")

type noSources struct{}

func newSources(*slog.Logger) sources {
	return noSources{}
}

func (noSources) MediaSessions(context.Context) (protocol.HelperResult, error) {
	return protocol.HelperResult{}, errNotWindows
}

func (noSources) InstalledApps(context.Context, bool) ([]protocol.HelperApp, error) {
	return nil, errNotWindows
}

func (noSources) MediaChanges() <-chan struct{} {
	return nil
}
