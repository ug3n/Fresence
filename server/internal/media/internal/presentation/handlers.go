package presentation

import (
	"context"
	"encoding/hex"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/types/known/timestamppb"

	mediav1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/media/v1/mediav1connect"
	"github.com/ug3n/Fresence/server/internal/media/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type MediaHandler struct {
	media *application.Media
}

func (h MediaHandler) GetMedia(ctx context.Context, req *mediav1.GetMediaRequest) (*mediav1.GetMediaResponse, error) {
	caller, err := callerOf(ctx)
	if err != nil {
		return nil, err
	}
	url, err := h.media.Get(ctx, caller.Account, req.GetMediaId())
	if err != nil {
		return nil, toConnect(err)
	}
	return &mediav1.GetMediaResponse{Url: url.Value, ExpiresAt: timestamppb.New(url.Expires)}, nil
}

func (h MediaHandler) SetMediaTTL(ctx context.Context, req *mediav1.SetMediaTTLRequest) (*mediav1.SetMediaTTLResponse, error) {
	caller, err := callerOf(ctx)
	if err != nil {
		return nil, err
	}
	expires, err := h.media.SetTTL(ctx, caller.Account, req.GetMediaId(), req.GetTtl().AsDuration())
	if err != nil {
		return nil, toConnect(err)
	}
	return &mediav1.SetMediaTTLResponse{ExpiresAt: timestamppb.New(expires)}, nil
}

func (h MediaHandler) DeleteMedia(ctx context.Context, req *mediav1.DeleteMediaRequest) (*mediav1.DeleteMediaResponse, error) {
	caller, err := callerOf(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.media.Delete(ctx, caller.Account, req.GetMediaId()); err != nil {
		return nil, toConnect(err)
	}
	return &mediav1.DeleteMediaResponse{}, nil
}

func (h MediaHandler) SetMediaRooms(ctx context.Context, req *mediav1.SetMediaRoomsRequest) (*mediav1.SetMediaRoomsResponse, error) {
	caller, err := callerOf(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.media.SetRooms(ctx, caller.Account, req.GetMediaId(), req.GetGroupIds()); err != nil {
		return nil, toConnect(err)
	}
	return &mediav1.SetMediaRoomsResponse{}, nil
}

func MediaRegistration(media *application.Media) platform.RPCRegistration {
	return func(s *connect.Server) {
		mediav1connect.RegisterMediaServiceHandler(s, MediaHandler{media: media})
	}
}

func callerOf(ctx context.Context) (application.Caller, error) {
	principal, ok := platform.PrincipalFrom(ctx)
	if !ok {
		return application.Caller{}, connect.NewError(connect.CodeUnauthenticated, "invalid credentials")
	}
	account, err := hex.DecodeString(principal.Account)
	if err != nil {
		return application.Caller{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	device, err := hex.DecodeString(principal.Device)
	if err != nil {
		return application.Caller{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	return application.Caller{Account: account, Device: device}, nil
}
