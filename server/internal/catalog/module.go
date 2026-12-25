package catalog

import (
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/presentation"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// Tuning is supplied by tests that need a shorter timer or a smaller cap than the production one.
type Tuning struct {
	// WriteStall is how long a release download client may take no bytes before it is dropped.
	WriteStall time.Duration
	// DownloadPace is the least a release download may be taken at.
	DownloadPace platform.Pace
	// PackTotal caps the bytes of the packs of all accounts; zero keeps 512 MiB.
	PackTotal int64
}

var Module = fx.Module("catalog",
	fx.Provide(fx.Private,
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.PackStore))),
		func(d Devices) platform.SessionDevices { return d },
		func(cfg platform.Config) application.Releases { return infrastructure.NewGitHub(cfg.GitHubURL) },
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) application.PackTuning {
			if in.Tuning == nil {
				return application.PackTuning{}
			}
			return application.PackTuning{Total: in.Tuning.PackTotal}
		},
		application.NewPacks,
		application.NewMirror,
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) presentation.Settings {
			if in.Tuning == nil {
				return presentation.Settings{}
			}
			return presentation.Settings{WriteStall: in.Tuning.WriteStall, Pace: in.Tuning.DownloadPace}
		},
		presentation.NewDownloads,
	),
	platform.ProvideRPC(presentation.PackRegistration),
	releaseRoutes(presentation.ReleasesPath),
	releaseRoutes(presentation.FormerReleasesPath),
	platform.ProvideSubscriber(presentation.AccountGoneSubscription),
)

func releaseRoutes(prefix string) fx.Option {
	return fx.Options(
		platform.ProvideRoute(presentation.LatestReleaseRoute(prefix)),
		platform.ProvideRoute(presentation.LatestAssetRoute(prefix)),
		platform.ProvideRoute(presentation.TagAssetRoute(prefix)),
	)
}
