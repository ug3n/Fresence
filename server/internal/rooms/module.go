package rooms

import (
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/presentation"
)

var Module = fx.Module("rooms",
	fx.Provide(fx.Private,
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.Store))),
		func(in struct {
			fx.In
			Config platform.Config
			Tuning *Tuning `optional:"true"`
		},
		) application.Settings {
			settings := application.Settings{CommitGap: in.Config.CommitGap, TotalLogLimit: in.Config.RoomLogTotalLimit}
			if in.Tuning != nil {
				settings.Tuning = *in.Tuning
			}
			return settings
		},
		func(s *platform.OutboxSpan) application.Backlog { return s },
		application.NewRooms,
		application.NewAccounts,
		application.NewDirectory,
		application.NewLogCensus,
	),
	fx.Provide(
		// Not private, so that a test can decorate it: fx applies the app's decorators to shared values only.
		func() application.HoldAnswer { return platform.HoldLargeAnswer },
		func(r *application.Rooms) Janitor { return r },
		func(d *application.Directory) Directory { return d },
		func(d *application.Directory) Census { return d },
		fx.Annotate(func(a *application.Accounts) platform.AccountHook { return a }, fx.ResultTags(`group:"account_hooks"`)),
	),
	platform.ProvideRPC(presentation.RoomRegistration),
	platform.ProvideSubscriber(presentation.AccountGoneSubscription),
	platform.ProvideSubscriber(presentation.DeviceRevokedSubscription),
	fx.Invoke(
		func(lc fx.Lifecycle, r *application.Rooms) { lc.Append(fx.StartStopHook(r.Start, r.Stop)) },
		func(*application.LogCensus) {},
	),
)
