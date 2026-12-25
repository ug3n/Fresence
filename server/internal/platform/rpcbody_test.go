package platform_test

import (
	"bufio"
	"context"
	"fmt"
	"net"
	"net/http"
	"net/netip"
	"strconv"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connecthttp"
	"go.uber.org/fx"
	"google.golang.org/protobuf/reflect/protoreflect"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	healthv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1/healthv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

// tokenAccounts signs every token in as the account of the same name.
type tokenAccounts struct{}

func (tokenAccounts) Authenticate(_ context.Context, token string) (platform.Principal, error) {
	return platform.Principal{Account: token, Device: "d1"}, nil
}

func echoing(method protoreflect.MethodDescriptor, procedure string, request, response func() any) connect.Method {
	return connect.Method{
		Spec: connect.Spec{StreamType: connect.StreamTypeUnary, Schema: method, Procedure: procedure},
		Handler: func(_ context.Context, _ connect.Spec, stream connect.ServerStream) error {
			if err := stream.Receive(request()); err != nil {
				return err
			}
			return stream.Send(response())
		},
	}
}

// bodyApp serves a public unary method, an authenticated one and a stream that sends its only message
// after lasts.
func bodyApp(t *testing.T, deadline, lasts time.Duration) *platformtest.TestApp {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) {
		c.UnaryTimeout = deadline
		c.TrustedProxies = append(c.TrustedProxies, netip.MustParsePrefix("127.0.0.0/8"))
	}
	health := healthv1.File_fresence_health_v1_health_proto.Services().Get(0).Methods().Get(0)
	publish := identityv1.File_fresence_identity_v1_identity_proto.Services().ByName("AccountService").Methods().ByName("PublishKeyPackages")
	subscribe := deliveryv1.File_fresence_delivery_v1_delivery_proto.Services().Get(0).Methods().Get(0)
	methods := platform.ProvideRPC(func() platform.RPCRegistration {
		return func(s *connect.Server) {
			s.Register(
				echoing(health, healthv1connect.HealthServiceCheckProcedure,
					func() any { return &healthv1.CheckRequest{} }, func() any { return &healthv1.CheckResponse{} }),
				echoing(publish, identityv1connect.AccountServicePublishKeyPackagesProcedure,
					func() any { return &identityv1.PublishKeyPackagesRequest{} },
					func() any { return &identityv1.PublishKeyPackagesResponse{} }),
				connect.Method{
					Spec: connect.Spec{StreamType: connect.StreamTypeServer, Schema: subscribe, Procedure: deliveryv1connect.DeliveryServiceSubscribeProcedure},
					Handler: func(ctx context.Context, _ connect.Spec, stream connect.ServerStream) error {
						if err := stream.Receive(&deliveryv1.SubscribeRequest{}); err != nil {
							return err
						}
						if err := stream.SendHeaders(); err != nil {
							return err
						}
						select {
						case <-ctx.Done():
							return fmt.Errorf("stream ended early: %w", ctx.Err())
						case <-time.After(lasts):
							return stream.Send(&deliveryv1.SubscribeResponse{})
						}
					},
				},
			)
		}
	})
	app, err := platformtest.Start(t, deps, methods, fx.Provide(func() platform.Authenticator { return tokenAccounts{} }))
	if err != nil {
		t.Fatal(err)
	}
	return app
}

// stalled is a request that announces size bytes, sends sent of them and leaves the connection open.
type stalled struct {
	procedure  string
	from       string
	token      string
	size, sent int
}

func unfinished(procedure, from, token string, size int) stalled {
	return stalled{procedure: procedure, from: from, token: token, size: size, sent: size - 1}
}

func stall(t *testing.T, app *platformtest.TestApp, s stalled) net.Conn {
	t.Helper()
	conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", strings.TrimPrefix(app.ListenURL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close() })
	authorization := ""
	if s.token != "" {
		authorization = "Authorization: Bearer " + s.token + "\r\n"
	}
	_, _ = fmt.Fprintf(conn, "POST %s HTTP/1.1\r\nHost: x\r\nContent-Type: application/proto\r\n%s"+
		"X-Forwarded-For: %s\r\nContent-Length: %d\r\n\r\n", s.procedure, authorization, s.from, s.size)
	// The server may refuse the request and close before the whole body is written.
	_, _ = conn.Write(make([]byte, s.sent))
	return conn
}

// answer returns the status the server sent within the wait, or 0.
func answer(t *testing.T, conn net.Conn, wait time.Duration) int {
	t.Helper()
	if err := conn.SetReadDeadline(time.Now().Add(wait)); err != nil {
		t.Fatal(err)
	}
	res, err := http.ReadResponse(bufio.NewReader(conn), nil)
	if err != nil {
		return 0
	}
	_ = res.Body.Close()
	return res.StatusCode
}

// overflows sends bodies like s until one is refused and returns the held ones. A held one is kept open: the
// server may read it before a body sent earlier, which then gets the refusal in its stead.
func overflows(t *testing.T, app *platformtest.TestApp, s stalled) (held []net.Conn) {
	t.Helper()
	platformtest.Eventually(t, "the refusal", func() bool {
		conn := stall(t, app, s)
		status := answer(t, conn, 500*time.Millisecond)
		if status == 0 {
			held = append(held, conn)
			return false
		}
		if status != http.StatusTooManyRequests {
			t.Fatalf("a body of %q over the cap answered %d, want %d", s.token, status, http.StatusTooManyRequests)
		}
		return true
	})
	return held
}

// overSocket is a client whose calls have request bodies: app.Client calls in process.
func overSocket(app *platformtest.TestApp) *connect.Client {
	return connect.NewClient(connecthttp.NewTransport(http.DefaultClient, app.ListenURL))
}

func publish(t *testing.T, app *platformtest.TestApp, token string, size int) error {
	t.Helper()
	ctx, info := connect.NewClientContext(t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+token)
	_, err := identityv1connect.NewAccountServiceClient(overSocket(app)).PublishKeyPackages(ctx,
		&identityv1.PublishKeyPackagesRequest{KeyPackages: [][]byte{make([]byte, size)}})
	return err //nolint:wrapcheck // the test reports the call's error as it is
}

func TestStalledRequestBodyIsDroppedAtTheUnaryDeadline(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, time.Second, 0)
	for _, procedure := range []string{
		healthv1connect.HealthServiceCheckProcedure,
		identityv1connect.AccountServicePublishKeyPackagesProcedure,
	} {
		conn := stall(t, app, unfinished(procedure, "203.0.113.1", "a1", 1<<10))
		if got := answer(t, conn, 5*time.Second); got != http.StatusGatewayTimeout {
			t.Errorf("%s with a stalled body answered %d, want %d", procedure, got, http.StatusGatewayTimeout)
		}
	}
}

func TestRefusedRequestBodyIsAnsweredBeforeItArrives(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	const (
		public  = healthv1connect.HealthServiceCheckProcedure
		session = identityv1connect.AccountServicePublishKeyPackagesProcedure
	)
	for name, c := range map[string]struct {
		request stalled
		want    int
	}{
		"no session":            {unfinished(session, "203.0.113.1", "", 1<<10), http.StatusUnauthorized},
		"no session, large":     {unfinished(session, "203.0.113.1", "", 1<<20), http.StatusUnauthorized},
		"public, too large":     {stalled{public, "203.0.113.1", "", 128 << 10, 10}, http.StatusTooManyRequests},
		"public, far too large": {unfinished(public, "203.0.113.1", "", 4<<20), http.StatusTooManyRequests},
		"session, too large":    {stalled{session, "203.0.113.1", "a1", 8 << 20, 10}, http.StatusTooManyRequests},
	} {
		if got := answer(t, stall(t, app, c.request), 5*time.Second); got != c.want {
			t.Errorf("%s: a stalled body answered %d, want %d", name, got, c.want)
		}
	}
}

func TestStalledBodiesWithoutASessionOfOneNetworkLeaveAnotherServed(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	const (
		procedure = healthv1connect.HealthServiceCheckProcedure
		// 256 KiB of a network in bodies charged the least, 32 KiB.
		perNetwork = 8
	)
	for range perNetwork {
		stall(t, app, unfinished(procedure, "203.0.113.1", "", 1<<10))
	}
	overflows(t, app, unfinished(procedure, "203.0.113.1", "", 1<<10))
	if got := answer(t, stall(t, app, unfinished(procedure, "203.0.113.2", "", 1<<10)), 200*time.Millisecond); got != 0 {
		t.Fatalf("a body of another network answered %d", got)
	}
}

func TestABodyOverTheLimitIsRefusedWithAReason(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	platformtest.Expect(t, publish(t, app, "a0", 5<<20), connect.CodeResourceExhausted, "request_too_large")
}

// A client drops a commit refused without this reason and wait.
func TestARefusalForRoomTellsTheClientToWaitAndRetry(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	const (
		procedure = identityv1connect.AccountServicePublishKeyPackagesProcedure
		large     = 1 << 20
	)
	var held []net.Conn
	for range 4 {
		held = append(held, stall(t, app, unfinished(procedure, "203.0.113.1", "a0", large)))
	}
	held = append(held, overflows(t, app, unfinished(procedure, "203.0.113.2", "a0", large))...)
	// Bodies read at once can be refused together, which leaves less held than the share.
	var err error
	platformtest.Eventually(t, "a refused call", func() bool {
		if err = publish(t, app, "a0", large); err == nil {
			held = append(held, stall(t, app, unfinished(procedure, "203.0.113.2", "a0", large)))
		}
		return err != nil
	})
	platformtest.Expect(t, err, connect.CodeResourceExhausted, "rate_limited")
	wait, _ := strconv.Atoi(platformtest.ErrorInfo(err).GetMetadata()["retry_after_ms"])
	if wait < 1000 || wait >= 3000 {
		t.Fatalf("retry_after_ms = %d, want 1000 to 3000", wait)
	}
	if err := publish(t, app, "other", large); err != nil {
		t.Fatalf("a large call of another account: %v", err)
	}
	if _, err := healthv1connect.NewHealthServiceClient(overSocket(app)).Check(t.Context(), &healthv1.CheckRequest{}); err != nil {
		t.Fatalf("a call without a session: %v", err)
	}
	for _, conn := range held {
		_ = conn.Close()
	}
	platformtest.Eventually(t, "freed bytes", func() bool { return publish(t, app, "a0", large) == nil })
}

func TestOpenStreamsHoldNothingOfTheShareOfTheirAccount(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 3*time.Second)
	client := deliveryv1connect.NewDeliveryServiceClient(overSocket(app))
	// More than the 20 streams that fill the share of an account at 32 KiB each.
	var feeds []func() error
	for range 40 {
		ctx, info := connect.NewClientContext(t.Context())
		info.RequestHeader().Set("Authorization", "Bearer a0")
		feed, err := client.Subscribe(ctx, &deliveryv1.SubscribeRequest{})
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { _ = feed.Close() })
		feeds = append(feeds, func() error {
			_, err := feed.Receive()
			return err //nolint:wrapcheck // the test reports the call's error as it is
		})
	}
	for i, receive := range feeds {
		if err := receive(); err != nil {
			t.Fatalf("stream %d: %v", i, err)
		}
	}
}

func TestSubscribeOutlivesTheBodyDeadlineAndTheConnectionServesTheNextRequest(t *testing.T) {
	t.Parallel()
	const deadline = 500 * time.Millisecond
	app := bodyApp(t, deadline, 3*deadline)
	for name, protocol := range map[string]func(*http.Protocols){
		"HTTP/1.1": func(p *http.Protocols) { p.SetHTTP1(true) },
		"h2c":      func(p *http.Protocols) { p.SetUnencryptedHTTP2(true) },
	} {
		protocols := new(http.Protocols)
		protocol(protocols)
		dials := 0
		transport := &http.Transport{Protocols: protocols, DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			dials++
			return new(net.Dialer).DialContext(ctx, network, addr)
		}}
		t.Cleanup(transport.CloseIdleConnections)
		client := connect.NewClient(connecthttp.NewTransport(&http.Client{Transport: transport}, app.ListenURL))
		// The write deadline of a unary answer must not reach the stream that follows it on the connection.
		if _, err := healthv1connect.NewHealthServiceClient(client).Check(t.Context(), &healthv1.CheckRequest{}); err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		ctx, info := connect.NewClientContext(t.Context())
		info.RequestHeader().Set("Authorization", "Bearer t")
		feed, err := deliveryv1connect.NewDeliveryServiceClient(client).Subscribe(ctx, &deliveryv1.SubscribeRequest{})
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if _, err := feed.Receive(); err != nil {
			t.Fatalf("%s: a stream longer than the body deadline: %v", name, err)
		}
		_, _ = feed.Receive()
		_ = feed.Close()
		time.Sleep(2 * deadline)
		if _, err := healthv1connect.NewHealthServiceClient(client).Check(t.Context(), &healthv1.CheckRequest{}); err != nil {
			t.Fatalf("%s: the next request on the connection: %v", name, err)
		}
		if dials != 1 {
			t.Errorf("%s: %d connections, want the first one kept", name, dials)
		}
	}
}
