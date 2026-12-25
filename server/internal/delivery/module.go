package delivery

import (
	"context"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/presentation"
	"github.com/ug3n/Fresence/server/internal/platform"
)

var Module = fx.Module("delivery",
	fx.Provide(fx.Private,
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.Store)), fx.As(new(application.NoticeStore))),
		func(s application.Store) application.LastSeenStore { return s },
		func(s application.Store) application.PushStore { return s },
		providePushSender,
		fx.Annotate(infrastructure.NewWire, fx.As(new(application.Wire))),
		fx.Annotate(infrastructure.NewPresenceStore, fx.As(new(application.PresenceStore))),
		func(d Devices) application.Devices { return d },
		func(r Rooms) application.Rooms { return r },
		func(c Chains) application.ChainHeads { return c },
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) application.Tuning {
			if in.Tuning == nil {
				return application.Tuning{}
			}
			return *in.Tuning
		},
		application.NewNotices,
		application.NewPushTargets,
		application.NewWakes,
		application.NewPresence,
		application.NewHub,
	),
	fx.Provide(func(n *application.Notices) NoticeBoard { return n }),
	platform.ProvideRPC(presentation.Registration),
	subscriptions,
	fx.Invoke(func(lc fx.Lifecycle, h *application.Hub) {
		ctx, cancel := context.WithCancel(context.Background())
		lc.Append(fx.StartStopHook(
			func(context.Context) error { return h.Start(ctx) },
			func(context.Context) error {
				h.Stop()
				cancel()
				return nil
			},
		))
	}),
)
