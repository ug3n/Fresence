package delivery

import (
	"context"
	"fmt"
	"net/http"
	"os"
	"time"

	"go.uber.org/fx"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/infrastructure/fcm"
	"github.com/ug3n/Fresence/server/internal/platform"
)

// PushSender delivers an empty wake to a push token; a test supplies its own.
type PushSender interface {
	Push(ctx context.Context, token string) (gone bool, err error)
}

const fcmTimeout = 10 * time.Second

func newFCMSender(path string) (PushSender, error) {
	credentials, err := os.ReadFile(path) //nolint:gosec // the operator names the file in FRESENCE_FCM_CREDENTIALS
	if err != nil {
		return nil, fmt.Errorf("FRESENCE_FCM_CREDENTIALS: %w", err)
	}
	sender, err := fcm.New(credentials, &http.Client{Timeout: fcmTimeout})
	if err != nil {
		return nil, fmt.Errorf("FRESENCE_FCM_CREDENTIALS: %w", err)
	}
	return sender, nil
}

type disabledSender struct{}

func (disabledSender) Push(context.Context, string) (bool, error) {
	return false, application.ErrPushDisabled
}

func providePushSender(in struct {
	fx.In
	Config platform.Config
	Sender PushSender `optional:"true"`
},
) (application.PushSender, error) {
	switch {
	case in.Sender != nil:
		return in.Sender, nil
	case in.Config.FCMCredentials == "":
		return disabledSender{}, nil
	}
	return newFCMSender(in.Config.FCMCredentials)
}
