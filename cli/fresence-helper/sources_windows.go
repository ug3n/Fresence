package main

import (
	"context"
	"log/slog"

	"github.com/ug3n/Fresence/cli/fresence-helper/smtc"
	"github.com/ug3n/Fresence/cli/fresence-helper/startmenu"
	protocol "github.com/ug3n/Fresence/protocol/go"
)

type windowsSources struct {
	media *smtc.Sessions
}

func newSources(log *slog.Logger) sources {
	return windowsSources{media: smtc.New(log)}
}

func (s windowsSources) MediaSessions(ctx context.Context) (protocol.HelperResult, error) {
	listed, current, err := s.media.Snapshot(ctx)
	if err != nil {
		return protocol.HelperResult{}, err
	}
	return protocol.HelperResult{Sessions: listed, Current: current}, nil
}

func (s windowsSources) MediaChanges() <-chan struct{} {
	return s.media.Changes()
}

func (windowsSources) InstalledApps(ctx context.Context, icons bool) ([]protocol.HelperApp, error) {
	apps, err := startmenu.Apps(ctx, icons)
	if err != nil {
		return nil, err
	}
	out := make([]protocol.HelperApp, 0, len(apps))
	for _, a := range apps {
		app := protocol.HelperApp{ID: a.ID, Label: a.Label}
		if a.Exe != "" {
			app.Exe = &a.Exe
		}
		if len(a.Icon) > 0 {
			icon := protocol.BytesOf(a.Icon)
			app.Icon = &icon
		}
		out = append(out, app)
	}
	return out, nil
}
