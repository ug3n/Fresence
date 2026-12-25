package platform

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"time"

	"connectrpc.com/connect/v2"
	"github.com/prometheus/client_golang/prometheus"
	"go.opentelemetry.io/otel/trace"
	"go.uber.org/fx"
)

const (
	readHeaderTimeout = 5 * time.Second
	// Above the 2 minutes after which Caddy drops an idle upstream connection, so the proxy never reuses one this
	// server has just closed. Not a read or write timeout: Subscribe streams and media downloads run long.
	defaultIdleTimeout = 3 * time.Minute
	maxReadFrame       = 16 << 10
)

type RPCRegistration func(*connect.Server)

type Route struct {
	Pattern string
	Handler http.Handler
}

func NewRPCServer(registrations []RPCRegistration, interceptors ...connect.ServerInterceptor) *connect.Server {
	server := connect.NewServer(interceptors...)
	for _, register := range registrations {
		register(server)
	}
	return server
}

func NewMux(server *connect.Server, bodies *RPCBodies, tp trace.TracerProvider, registry *prometheus.Registry, routes []Route) *http.ServeMux {
	mux := http.NewServeMux()
	bodies.mount(mux, server)
	metrics := newRouteMetrics(registry)
	for _, r := range routes {
		r = traceRoute(metrics.measure(r), tp)
		mux.Handle(r.Pattern, r.Handler)
	}
	return mux
}

type HTTPServer struct {
	cfg      Config
	log      *slog.Logger
	srv      *http.Server
	listener net.Listener
	app      fx.Shutdowner
}

func NewHTTPServer(cfg Config, log *slog.Logger, handler http.Handler, app fx.Shutdowner) *HTTPServer {
	protocols := new(http.Protocols)
	protocols.SetHTTP1(true)
	protocols.SetUnencryptedHTTP2(true)
	return &HTTPServer{
		cfg: cfg,
		log: log,
		app: app,
		srv: &http.Server{
			Handler:           handler,
			Protocols:         protocols,
			ReadHeaderTimeout: readHeaderTimeout,
			IdleTimeout:       cmp.Or(cfg.IdleTimeout, defaultIdleTimeout),
			HTTP2: &http.HTTP2Config{
				// An HTTP/2 write deadline resets a stream with a frame, which a peer that reads nothing never lets out.
				WriteByteTimeout: cmp.Or(cfg.UnaryTimeout, defaultUnaryTimeout),
				// A handler gets nothing of a frame before all of it is in. OkHttp fills the 1 MiB net/http allows by
				// default, so a slow body would look like a silent one.
				MaxReadFrameSize: maxReadFrame,
			},
			ErrorLog: slog.NewLogLogger(log.Handler(), slog.LevelWarn),
		},
	}
}

// Start listens before returning so a busy port fails startup, then serves in the background and ends the app
// with exit code 1 if serving fails.
// Request contexts derive from http.Server's background base, not from ctx.
func (s *HTTPServer) Start(ctx context.Context) error {
	lc := net.ListenConfig{Control: limitUnsent}
	// Go listens with MPTCP by default, and such a socket does not hand the limit on to what it accepts.
	lc.SetMultipathTCP(false)
	ln, err := lc.Listen(ctx, "tcp", s.cfg.Addr)
	if err != nil {
		return fmt.Errorf("listen %s: %w", s.cfg.Addr, err)
	}
	s.listener = ln
	s.log.InfoContext(ctx, "http_server_started", "addr", ln.Addr().String())
	go func() {
		if err := s.srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			s.log.ErrorContext(ctx, "http_server_failed", "error", err.Error())
			_ = s.app.Shutdown(fx.ExitCode(1))
		}
	}()
	return nil
}

func (s *HTTPServer) Addr() net.Addr {
	return s.listener.Addr()
}

func (s *HTTPServer) Stop(ctx context.Context) error {
	ctx, cancel := context.WithTimeout(ctx, s.cfg.ShutdownTimeout)
	defer cancel()
	if err := s.srv.Shutdown(ctx); err != nil {
		err = errors.Join(err, s.srv.Close())
		s.log.WarnContext(ctx, "http_server_stop_timed_out", "error", err.Error())
		return err
	}
	s.log.InfoContext(ctx, "http_server_stopped")
	return nil
}
