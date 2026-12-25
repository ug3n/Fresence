package identity

import (
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"os"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/infrastructure/playintegrity"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const integrityTimeout = 10 * time.Second

var errHalfIntegrityConfig = errors.New("FRESENCE_PLAY_INTEGRITY_CREDENTIALS and FRESENCE_PLAY_PACKAGE are set together or not at all")

type registrationDeps struct {
	fx.In
	Registry *prometheus.Registry
	Store    application.Store
	Tx       platform.TxManager
	Clock    platform.Clock
	Settings application.Settings
	Config   platform.Config
	Log      *slog.Logger
	Provided IntegrityVerifier `optional:"true"`
}

// newRegistration takes a verifier from the app when one is provided and builds the Play Integrity one from
// the config otherwise; with neither, integrity proofs are off.
func newRegistration(in registrationDeps) (*application.Registration, error) {
	verifier := in.Provided
	if verifier == nil {
		var err error
		if verifier, err = playVerifier(in); err != nil {
			return nil, err
		}
	}
	return application.NewRegistration(in.Registry, in.Store, in.Tx, in.Clock, in.Settings, verifier), nil
}

func playVerifier(in registrationDeps) (IntegrityVerifier, error) {
	path, pkg := in.Config.PlayIntegrityCredentials, in.Config.PlayPackage
	if path == "" && pkg == "" {
		return application.DisabledIntegrity{}, nil
	}
	if path == "" || pkg == "" {
		return nil, errHalfIntegrityConfig
	}
	credentials, err := os.ReadFile(path) //nolint:gosec // the operator names the file in FRESENCE_PLAY_INTEGRITY_CREDENTIALS
	if err != nil {
		return nil, fmt.Errorf("FRESENCE_PLAY_INTEGRITY_CREDENTIALS: %w", err)
	}
	verifier, err := playintegrity.New(credentials, pkg, &http.Client{Timeout: integrityTimeout}, in.Clock, in.Log)
	if err != nil {
		return nil, fmt.Errorf("FRESENCE_PLAY_INTEGRITY_CREDENTIALS: %w", err)
	}
	return verifier, nil
}
