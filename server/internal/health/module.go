package health

import (
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/health/internal/application"
	"github.com/ug3n/Fresence/server/internal/health/internal/presentation"
	"github.com/ug3n/Fresence/server/internal/platform"
)

var Module = fx.Module("health",
	fx.Provide(fx.Private, fx.Annotate(application.NewReadiness, fx.ParamTags(`group:"readiness"`, ``))),
	platform.ProvideRPC(presentation.Registration),
)
