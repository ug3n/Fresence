package platform_test

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"golang.org/x/net/http2"
	"golang.org/x/net/http2/hpack"
	"google.golang.org/protobuf/types/known/wrapperspb"

	"github.com/ug3n/Fresence/protocol/go/gen/fresence/health/v1/healthv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

const (
	// Larger than what the kernel buffers on both ends of a connection.
	largeAnswer = 16 << 20
	// The accounts whose answers of largeAnswer bytes fill the pool of large answers.
	accountsFillingThePool = 4

	deadlineOutlivingTheTest = 5 * time.Minute
	deadlineTheTestWaitsFor  = 2 * time.Second
)

// answerApp serves one authenticated unary method that answers every call with largeAnswer bytes.
func answerApp(t *testing.T, deadline time.Duration) *platformtest.TestApp {
	t.Helper()
	deps := platformtest.NewDeps(t)
	deps.Tune = func(c *platform.Config) { c.UnaryTimeout = deadline }
	publish := identityv1.File_fresence_identity_v1_identity_proto.Services().ByName("AccountService").Methods().ByName("PublishKeyPackages")
	methods := platform.ProvideRPC(func() platform.RPCRegistration {
		return func(s *connect.Server) {
			s.Register(connect.Method{
				Spec: connect.Spec{StreamType: connect.StreamTypeUnary, Schema: publish, Procedure: identityv1connect.AccountServicePublishKeyPackagesProcedure},
				Handler: func(ctx context.Context, _ connect.Spec, stream connect.ServerStream) error {
					if err := stream.Receive(&identityv1.PublishKeyPackagesRequest{}); err != nil {
						return err
					}
					if err := platform.HoldLargeAnswer(ctx, largeAnswer); err != nil {
						return err
					}
					return stream.Send(&wrapperspb.BytesValue{Value: make([]byte, largeAnswer)})
				},
			})
		}
	})
	app, err := platformtest.Start(t, deps, methods, fx.Provide(func() platform.Authenticator { return tokenAccounts{} }))
	if err != nil {
		t.Fatal(err)
	}
	return app
}

func unread(t *testing.T, app *platformtest.TestApp, token string) net.Conn {
	t.Helper()
	conn := stall(t, app, stalled{procedure: identityv1connect.AccountServicePublishKeyPackagesProcedure, token: token})
	shrinkReadBuffer(t, conn)
	return conn
}

func shrinkReadBuffer(t *testing.T, conn net.Conn) {
	t.Helper()
	tcp, ok := conn.(*net.TCPConn)
	if !ok {
		t.Fatalf("%T is not a TCP connection", conn)
	}
	if err := tcp.SetReadBuffer(4096); err != nil {
		t.Fatal(err)
	}
}

// unreadHTTP2 asks over HTTP/2 with flow control windows wide open, so only the socket holds the answer back,
// and reads no further than the first bytes.
func unreadHTTP2(t *testing.T, app *platformtest.TestApp, token string) {
	t.Helper()
	var headers bytes.Buffer
	encoder := hpack.NewEncoder(&headers)
	for _, field := range [][2]string{
		{":method", "POST"},
		{":scheme", "http"},
		{":authority", "stand"},
		{":path", identityv1connect.AccountServicePublishKeyPackagesProcedure},
		{"authorization", "Bearer " + token},
		{"content-type", "application/proto"},
	} {
		if err := encoder.WriteField(hpack.HeaderField{Name: field[0], Value: field[1]}); err != nil {
			t.Fatal(err)
		}
	}
	conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", strings.TrimPrefix(app.ListenURL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close() })
	shrinkReadBuffer(t, conn)
	if _, err := io.WriteString(conn, http2.ClientPreface); err != nil {
		t.Fatal(err)
	}
	framer := http2.NewFramer(conn, conn)
	for _, err := range []error{
		framer.WriteSettings(http2.Setting{ID: http2.SettingInitialWindowSize, Val: 1<<31 - 1}),
		framer.WriteWindowUpdate(0, 1<<30),
		framer.WriteHeaders(http2.HeadersFrameParam{StreamID: 1, BlockFragment: headers.Bytes(), EndHeaders: true, EndStream: true}),
	} {
		if err != nil {
			t.Fatal(err)
		}
	}
	for {
		frame, err := framer.ReadFrame()
		if err != nil {
			t.Fatal(err)
		}
		if _, answered := frame.(*http2.HeadersFrame); answered {
			return
		}
	}
}

// statusOfOneMore is what the next large call of the account gets.
func statusOfOneMore(t *testing.T, app *platformtest.TestApp, token string) int {
	t.Helper()
	return answer(t, unread(t, app, token), 10*time.Second)
}

// leaveUnread leaves one large answer of each account unread.
func leaveUnread(t *testing.T, app *platformtest.TestApp, overHTTP2 bool, tokens ...string) {
	t.Helper()
	for _, token := range tokens {
		if overHTTP2 {
			unreadHTTP2(t, app, token)
			continue
		}
		if _, err := io.ReadFull(unread(t, app, token), make([]byte, 1)); err != nil {
			t.Fatal(err)
		}
	}
}

func fillThePool(t *testing.T, app *platformtest.TestApp, overHTTP2 bool) {
	t.Helper()
	for i := range accountsFillingThePool {
		leaveUnread(t, app, overHTTP2, fmt.Sprintf("stalling%d", i))
	}
}

func expectAnUnreadAnswerToStopItsAccountOnly(t *testing.T, overHTTP2 bool) {
	t.Helper()
	app := answerApp(t, deadlineOutlivingTheTest)
	leaveUnread(t, app, overHTTP2, "stalling")
	if got := statusOfOneMore(t, app, "stalling"); got != http.StatusTooManyRequests {
		t.Errorf("one more large answer of the account got status %d, want %d", got, http.StatusTooManyRequests)
	}
	if got := statusOfOneMore(t, app, "other"); got != http.StatusOK {
		t.Errorf("another account got status %d, want %d", got, http.StatusOK)
	}
}

func expectUnreadAnswersToComeBack(t *testing.T, overHTTP2 bool) {
	t.Helper()
	app := answerApp(t, deadlineTheTestWaitsFor)
	fillThePool(t, app, overHTTP2)
	platformtest.Eventually(t, "the unread answers to be dropped", func() bool {
		time.Sleep(deadlineTheTestWaitsFor / 4)
		return statusOfOneMore(t, app, "other") == http.StatusOK
	})
}

func TestUnreadAnswerStopsItsAccountOnly(t *testing.T) {
	t.Parallel()
	expectAnUnreadAnswerToStopItsAccountOnly(t, false)
}

func TestUnreadHTTP2AnswerStopsItsAccountOnly(t *testing.T) {
	t.Parallel()
	expectAnUnreadAnswerToStopItsAccountOnly(t, true)
}

func TestUnreadAnswersOfEnoughAccountsFillThePool(t *testing.T) {
	t.Parallel()
	app := answerApp(t, deadlineOutlivingTheTest)
	fillThePool(t, app, false)
	if got := statusOfOneMore(t, app, "other"); got != http.StatusTooManyRequests {
		t.Errorf("a large answer past the pool got status %d, want %d", got, http.StatusTooManyRequests)
	}
}

func TestUnreadAnswerIsDroppedAtTheUnaryDeadline(t *testing.T) {
	t.Parallel()
	expectUnreadAnswersToComeBack(t, false)
}

func TestUnreadHTTP2AnswerIsDroppedAtTheUnaryDeadline(t *testing.T) {
	t.Parallel()
	expectUnreadAnswersToComeBack(t, true)
}

func grpcStatusOfACheck(t *testing.T, app *platformtest.TestApp, protocols *http.Protocols) string {
	t.Helper()
	transport := &http.Transport{Protocols: protocols}
	t.Cleanup(transport.CloseIdleConnections)
	emptyMessage := make([]byte, 5)
	req, err := http.NewRequestWithContext(t.Context(), http.MethodPost,
		app.ListenURL+healthv1connect.HealthServiceCheckProcedure, bytes.NewReader(emptyMessage))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/grpc")
	req.Header.Set("Te", "trailers")
	res, err := transport.RoundTrip(req)
	if err != nil {
		t.Fatal(err)
	}
	defer func() { _ = res.Body.Close() }()
	if _, err := io.Copy(io.Discard, res.Body); err != nil {
		t.Fatal(err)
	}
	return res.Trailer.Get("Grpc-Status")
}

func TestGRPCStatusReachesAClientBehindAnHTTP1Proxy(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, deadlineOutlivingTheTest, 0)
	http1, h2c := new(http.Protocols), new(http.Protocols)
	http1.SetHTTP1(true)
	h2c.SetUnencryptedHTTP2(true)
	for name, protocols := range map[string]*http.Protocols{"HTTP/1.1": http1, "h2c": h2c} {
		if got := grpcStatusOfACheck(t, app, protocols); got != "0" {
			t.Errorf("%s: grpc-status %q in the trailers, want 0", name, got)
		}
	}
}
