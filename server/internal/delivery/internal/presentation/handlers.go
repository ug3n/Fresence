package presentation

import (
	"context"
	"encoding/hex"
	"errors"

	"connectrpc.com/connect/v2"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type Handler struct {
	deliveryv1connect.UnimplementedDeliveryServiceHandler
	hub         *application.Hub
	pushTargets *application.PushTargets
	notices     *application.Notices
}

func (h Handler) SetPresence(ctx context.Context, req *deliveryv1.SetPresenceRequest) (*deliveryv1.SetPresenceResponse, error) {
	p, err := principal(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.hub.SetPresence(ctx, p, application.PresenceState{Present: req.GetPresent()}); err != nil {
		return nil, toConnect(err)
	}
	return &deliveryv1.SetPresenceResponse{}, nil
}

func (h Handler) SetPushTarget(ctx context.Context, req *deliveryv1.SetPushTargetRequest) (*deliveryv1.SetPushTargetResponse, error) {
	p, err := principal(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.pushTargets.Set(ctx, p, providerName(req.GetProvider()), req.GetToken()); err != nil {
		return nil, toConnect(err)
	}
	return &deliveryv1.SetPushTargetResponse{}, nil
}

func (h Handler) ClearPushTarget(ctx context.Context, _ *deliveryv1.ClearPushTargetRequest) (*deliveryv1.ClearPushTargetResponse, error) {
	p, err := principal(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.pushTargets.Clear(ctx, p); err != nil {
		return nil, toConnect(err)
	}
	return &deliveryv1.ClearPushTargetResponse{}, nil
}

func providerName(p deliveryv1.PushProvider) string {
	if p == deliveryv1.PushProvider_PUSH_PROVIDER_FCM {
		return application.ProviderFCM
	}
	return ""
}

func (h Handler) Subscribe(ctx context.Context, req *deliveryv1.SubscribeRequest, stream deliveryv1connect.DeliveryServiceSubscribeServerStream) error {
	p, err := principal(ctx)
	if err != nil {
		return err
	}
	if err := h.hub.Run(ctx, p, req, h.withNotice(ctx, stream.Send)); err != nil {
		if ctx.Err() != nil && errors.Is(err, ctx.Err()) {
			if errors.Is(err, context.DeadlineExceeded) {
				return connect.NewError(connect.CodeDeadlineExceeded, "deadline exceeded").WithCause(err)
			}
			return connect.NewError(connect.CodeCanceled, "canceled").WithCause(err)
		}
		return toConnect(err)
	}
	return nil
}

func Registration(hub *application.Hub, pushTargets *application.PushTargets, notices *application.Notices) platform.RPCRegistration {
	return func(s *connect.Server) {
		deliveryv1connect.RegisterDeliveryServiceHandler(s, Handler{hub: hub, pushTargets: pushTargets, notices: notices})
	}
}

func principal(ctx context.Context) (application.Principal, error) {
	p, ok := platform.PrincipalFrom(ctx)
	if !ok {
		return application.Principal{}, connect.NewError(connect.CodeUnauthenticated, "invalid credentials")
	}
	account, aerr := hex.DecodeString(p.Account)
	device, derr := hex.DecodeString(p.Device)
	if aerr != nil || derr != nil {
		return application.Principal{}, connect.NewError(connect.CodeInternal, "internal error")
	}
	return application.Principal{Account: account, Device: device, Expires: p.Expires}, nil
}
