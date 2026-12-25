package presentation

import (
	"context"

	"connectrpc.com/connect/v2"

	healthv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1/healthv1connect"
	"github.com/ug3n/Fresence/server/internal/health/internal/application"
	"github.com/ug3n/Fresence/server/internal/platform"
)

type Handler struct {
	readiness *application.Readiness
}

func (h Handler) Check(ctx context.Context, _ *healthv1.CheckRequest) (*healthv1.CheckResponse, error) {
	status := healthv1.CheckResponse_STATUS_NOT_SERVING
	if h.readiness.Ready(ctx) {
		status = healthv1.CheckResponse_STATUS_SERVING
	}
	return &healthv1.CheckResponse{Status: status}, nil
}

func Registration(readiness *application.Readiness) platform.RPCRegistration {
	return func(s *connect.Server) {
		healthv1connect.RegisterHealthServiceHandler(s, Handler{readiness: readiness})
	}
}
