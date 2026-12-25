package stats

import (
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/stats/internal/application"
	"github.com/ug3n/Fresence/server/internal/stats/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/stats/internal/presentation"
)

var Module = fx.Module("stats",
	fx.Provide(fx.Private,
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.ActivityStore)), fx.As(new(application.RollupStore))),
		func(a Accounts) application.Accounts { return a },
		func(r Rooms) application.Rooms { return r },
		func(m Media) application.Media { return m },
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) application.RecorderSettings {
			if in.Tuning == nil {
				return application.RecorderSettings{}
			}
			return application.RecorderSettings{QueueSize: in.Tuning.QueueSize}
		},
		application.NewRecorder,
		application.NewRollup,
		application.NewRoomActivity,
	),
	fx.Provide(func(c *presentation.Calls) platform.CallObserver { return c }),
	fx.Provide(fx.Private, presentation.NewCalls),
	fx.Provide(func(r *application.Rollup) Rollup { return r }),
	platform.ProvideSubscriber(presentation.AccountCreatedSubscription),
	platform.ProvideSubscriber(presentation.DevicePairedSubscription),
	platform.ProvideSubscriber(presentation.MediaStoredSubscription),
	platform.ProvideSubscriber(presentation.RoomCreatedSubscription),
	platform.ProvideSubscriber(presentation.MembershipChangedSubscription),
	platform.ProvideSubscriber(presentation.InviteCreatedSubscription),
	platform.ProvideSubscriber(presentation.AccountGoneSubscription),
	fx.Invoke(
		func(lc fx.Lifecycle, r *application.Recorder) { lc.Append(fx.StartStopHook(r.Start, r.Stop)) },
		func(lc fx.Lifecycle, r *application.Rollup) { lc.Append(fx.StartStopHook(r.Start, r.Stop)) },
	),
)
