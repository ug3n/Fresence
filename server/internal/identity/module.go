package identity

import (
	"errors"
	"fmt"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure"
	"github.com/ug3n/Fresence/server/internal/identity/internal/presentation"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const minKeyBytes = 16

var (
	errNoRegistrationKey = errors.New("FRESENCE_REGISTRATION_KEY must be at least 16 bytes while FRESENCE_REGISTRATION_PROOF is not off")
	errBadMode           = errors.New("want off, optional or required")
)

func settings(cfg platform.Config) (application.Settings, error) {
	origin, err := cfg.RequiredOrigin()
	if err != nil {
		return application.Settings{}, err //nolint:wrapcheck // the platform names the variable
	}
	registration, err := registrationSettings(cfg)
	if err != nil {
		return application.Settings{}, err
	}
	return application.Settings{Origin: origin, RegistrationLimit: cfg.RegistrationLimit, Registration: registration}, nil
}

func registrationSettings(cfg platform.Config) (application.RegistrationSettings, error) {
	mode := application.ProofMode(cfg.RegistrationProof)
	switch mode {
	case "":
		mode = application.ModeOff
	case application.ModeOff:
	case application.ModeOptional, application.ModeRequired:
		if len(cfg.RegistrationKey) < minKeyBytes {
			return application.RegistrationSettings{}, errNoRegistrationKey
		}
	default:
		return application.RegistrationSettings{}, fmt.Errorf("FRESENCE_REGISTRATION_PROOF: %w, got %q", errBadMode, cfg.RegistrationProof)
	}
	return application.RegistrationSettings{
		Mode: mode, Key: []byte(cfg.RegistrationKey), IntegrityLimit: cfg.RegistrationIntegrityLimit,
		Pow: application.PowParams(cfg.RegistrationPow),
	}, nil
}

var Module = fx.Module("identity",
	fx.Provide(fx.Private,
		settings,
		fx.Annotate(infrastructure.NewStore, fx.As(new(application.Store))),
		newRegistration,
		fx.Annotate(application.NewChain, fx.ParamTags(``, ``, ``, ``, ``, ``, `group:"account_hooks"`)),
		application.NewSessions,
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
		application.NewKeyPackages,
		application.NewProvision,
		application.NewCleanup,
		application.NewCensus,
		application.NewTiers,
		func(in struct {
			fx.In
			Rooms Rooms `optional:"true"`
		},
		) application.Rooms {
			if in.Rooms == nil {
				return nil
			}
			return in.Rooms
		},
		application.NewLinking,
	),
	fx.Provide(
		func(t *application.Tiers) platform.AccountTier { return t },
		func(s *application.Sessions) platform.Authenticator { return s },
		func(c *application.Chain) AccountEraser { return c },
		func(c *application.Chain) DeviceDirectory { return c },
		func(c *application.Chain) ChainHeads { return c },
		func(c *application.Census) Census { return c },
	),
	platform.ProvideRPC(presentation.AccountRegistration),
	platform.ProvideRPC(presentation.SessionRegistration),
	platform.ProvideSubscriber(presentation.MembershipSubscription),
	fx.Invoke(
		func(lc fx.Lifecycle, c *application.Cleanup) { lc.Append(fx.StartStopHook(c.Start, c.Stop)) },
		func(*application.Census) {},
	),
)
