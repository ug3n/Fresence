package media

import (
	"errors"
	"log/slog"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/media/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/media/internal/presentation"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const minSecretBytes = 16

var errNoSecret = errors.New("FRESENCE_MEDIA_URL_SECRET: want at least 16 bytes")

func settings(cfg platform.Config) (application.Settings, error) {
	origin, err := cfg.RequiredOrigin()
	if err != nil {
		return application.Settings{}, err //nolint:wrapcheck // the platform names the variable
	}
	if len(cfg.MediaURLSecret) < minSecretBytes {
		return application.Settings{}, errNoSecret
	}
	return application.Settings{Origin: origin, URLSecret: []byte(cfg.MediaURLSecret), TotalLimit: cfg.MediaTotalLimit}, nil
}

// Tuning is supplied by tests that need a shorter timer than the production one.
type Tuning struct {
	// WriteStall is how long a download client may take no bytes before it is dropped.
	WriteStall time.Duration
	// DownloadPace is the least a download may be taken at.
	DownloadPace platform.Pace
	// UploadLease is how long the lease of an upload lives without a renewal.
	UploadLease time.Duration
	// ReadStall is how long a PATCH may send no bytes before it is ended.
	ReadStall time.Duration
	// UploadPace is the least a request body of an upload may arrive at.
	UploadPace platform.Pace
}

var Module = fx.Module("media",
	fx.Provide(fx.Private,
		settings,
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) presentation.DownloadSettings {
			if in.Tuning == nil {
				return presentation.DownloadSettings{}
			}
			return presentation.DownloadSettings{WriteStall: in.Tuning.WriteStall, Pace: in.Tuning.DownloadPace}
		},
		func(in struct {
			fx.In
			Tuning *Tuning `optional:"true"`
		},
		) presentation.UploadSettings {
			if in.Tuning == nil {
				return presentation.UploadSettings{}
			}
			return presentation.UploadSettings{ReadStall: in.Tuning.ReadStall, Pace: in.Tuning.UploadPace}
		},
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.Store))),
		fx.Annotate(infrastructure.NewBlobs, fx.As(new(application.Blobs))),
		func(in struct {
			fx.In
			Pool   *pgxpool.Pool
			Log    *slog.Logger
			Tuning *Tuning `optional:"true"`
		},
		) *infrastructure.Locker {
			locker := infrastructure.NewLocker(in.Pool, in.Log)
			if in.Tuning == nil || in.Tuning.UploadLease == 0 {
				return locker
			}
			return locker.WithLease(in.Tuning.UploadLease)
		},
		func(l *infrastructure.Locker) application.UploadLocks { return l },
		infrastructure.NewTusStore,
		func(m Members) application.Members { return m },
		func(d Devices) platform.SessionDevices { return d },
		application.NewFreed,
		application.NewCreations,
		application.NewUploads,
		application.NewMedia,
		application.NewLifecycle,
		application.NewCensus,
	),
	fx.Provide(func(l *application.Lifecycle) Janitor { return l }),
	fx.Provide(func(m *application.Media) Census { return m }),
	platform.ProvideRPC(presentation.MediaRegistration),
	platform.ProvideRoute(presentation.UploadRoute),
	platform.ProvideRoute(presentation.DownloadRoute),
	platform.ProvideSubscriber(presentation.MembershipSubscription),
	platform.ProvideSubscriber(presentation.AccountGoneSubscription),
	fx.Invoke(
		func(lc fx.Lifecycle, l *application.Lifecycle) { lc.Append(fx.StartStopHook(l.Start, l.Stop)) },
		func(*application.Census) {},
	),
)
