package presentation

import (
	"context"
	"encoding/hex"
	"fmt"

	"connectrpc.com/connect/v2"

	catalogv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/catalog/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/catalog/v1/catalogv1connect"
	"github.com/ug3n/Fresence/server/internal/catalog/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type PackHandler struct {
	packs *application.Packs
}

func (h PackHandler) PutPack(ctx context.Context, req *catalogv1.PutPackRequest) (*catalogv1.PutPackResponse, error) {
	uploader, err := uploaderOf(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.packs.Put(ctx, uploader, req.GetPackId(), req.GetCiphertext()); err != nil {
		return nil, toConnect(err)
	}
	return &catalogv1.PutPackResponse{}, nil
}

func (h PackHandler) GetPack(ctx context.Context, req *catalogv1.GetPackRequest) (*catalogv1.GetPackResponse, error) {
	ciphertext, err := h.packs.Get(ctx, req.GetPackId())
	if err != nil {
		return nil, toConnect(err)
	}
	return &catalogv1.GetPackResponse{Ciphertext: ciphertext}, nil
}

func PackRegistration(packs *application.Packs) platform.RPCRegistration {
	return func(s *connect.Server) {
		catalogv1connect.RegisterPackServiceHandler(s, PackHandler{packs: packs})
	}
}

func uploaderOf(ctx context.Context) (application.Uploader, error) {
	principal, ok := platform.PrincipalFrom(ctx)
	if !ok {
		return application.Uploader{}, platform.InvalidCredentials()
	}
	account, err := hex.DecodeString(principal.Account)
	if err != nil {
		return application.Uploader{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(fmt.Errorf("principal account: %w", err))
	}
	device, err := hex.DecodeString(principal.Device)
	if err != nil {
		return application.Uploader{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(fmt.Errorf("principal device: %w", err))
	}
	return application.Uploader{Account: account, Device: device}, nil
}
