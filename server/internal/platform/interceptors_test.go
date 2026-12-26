package platform

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"strings"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connectinprocess"
	"connectrpc.com/connect/v2/connectproto"
	"google.golang.org/genproto/googleapis/rpc/errdetails"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protodesc"
	"google.golang.org/protobuf/reflect/protoreflect"
	"google.golang.org/protobuf/reflect/protoregistry"
	"google.golang.org/protobuf/types/descriptorpb"
	"google.golang.org/protobuf/types/known/emptypb"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	optionsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/options/v1"
)

type fixtureMethod struct {
	name    string
	access  optionsv1.Access
	handler func(ctx context.Context) error
}

func fixtureService(t *testing.T, methods []fixtureMethod) protoreflect.ServiceDescriptor {
	t.Helper()
	empty := ".google.protobuf.Empty"
	svc := &descriptorpb.ServiceDescriptorProto{Name: new("Fixture")}
	for _, m := range methods {
		opts := &descriptorpb.MethodOptions{}
		if m.access != optionsv1.Access_ACCESS_UNSPECIFIED {
			proto.SetExtension(opts, optionsv1.E_Access, m.access)
		}
		svc.Method = append(svc.Method, &descriptorpb.MethodDescriptorProto{
			Name: new(m.name), InputType: &empty, OutputType: &empty, Options: opts,
		})
	}
	file, err := protodesc.NewFile(&descriptorpb.FileDescriptorProto{
		Name:       new("fixture/v1/fixture.proto"),
		Package:    new("fixture.v1"),
		Syntax:     new("proto3"),
		Dependency: []string{"google/protobuf/empty.proto", "fresence/options/v1/access.proto"},
		Service:    []*descriptorpb.ServiceDescriptorProto{svc},
	}, protoregistry.GlobalFiles)
	if err != nil {
		t.Fatal(err)
	}
	return file.Services().Get(0)
}

type fixture struct {
	server *connect.Server
	client *connect.Client
	specs  map[string]connect.Spec
	logs   *bytes.Buffer
	clock  *stepClock
}

type stepClock struct{ now time.Time }

func (c *stepClock) Now() time.Time {
	c.now = c.now.Add(7 * time.Millisecond)
	return c.now
}

type fakeAuthenticator map[string]Principal

func (f fakeAuthenticator) Authenticate(_ context.Context, token string) (Principal, error) {
	if token == "broken-store" {
		return Principal{}, errors.New("store unreachable")
	}
	p, ok := f[token]
	if !ok {
		return Principal{}, ErrInvalidToken
	}
	return p, nil
}

func newFixture(t *testing.T, auth Authenticator, methods ...fixtureMethod) *fixture {
	t.Helper()
	f := &fixture{logs: new(bytes.Buffer), clock: &stepClock{}, specs: map[string]connect.Spec{}}
	desc := fixtureService(t, methods)
	log := slog.New(slog.NewJSONHandler(f.logs, nil))
	registration := func(s *connect.Server) {
		for i, m := range methods {
			spec := connect.Spec{
				StreamType: connect.StreamTypeUnary,
				Schema:     desc.Methods().Get(i),
				Procedure:  "/fixture.v1.Fixture/" + m.name,
			}
			f.specs[m.name] = spec
			s.Register(connect.Method{Spec: spec, Handler: func(ctx context.Context, _ connect.Spec, stream connect.ServerStream) error {
				if err := stream.Receive(&emptypb.Empty{}); err != nil {
					return err
				}
				if err := m.handler(ctx); err != nil {
					return err
				}
				return stream.Send(&emptypb.Empty{})
			}})
		}
	}
	f.server = NewRPCServer([]RPCRegistration{registration},
		LoggingInterceptor(log, f.clock), RecoveryInterceptor,
		ClientVersionGate(map[string]Version{"android": {0, 30, 0, ""}}), AccessInterceptor(auth))
	f.client = connect.NewClient(connectinprocess.New(f.server))
	return f
}

func (f *fixture) call(t *testing.T, method, token string) error {
	t.Helper()
	return f.callAs(t, method, token, "")
}

func (f *fixture) callAs(t *testing.T, method, token, client string) error {
	t.Helper()
	ctx, info := connect.NewClientContext(t.Context())
	if token != "" {
		info.RequestHeader().Set("Authorization", "Bearer "+token)
	}
	if client != "" {
		info.RequestHeader().Set(ClientHeader, client)
	}
	return f.client.CallUnary(ctx, f.specs[method], &emptypb.Empty{}, &emptypb.Empty{})
}

func (f *fixture) logLines(t *testing.T) []map[string]any {
	t.Helper()
	var lines []map[string]any
	for raw := range strings.SplitSeq(strings.TrimSpace(f.logs.String()), "\n") {
		var line map[string]any
		if err := json.Unmarshal([]byte(raw), &line); err != nil {
			t.Fatalf("log line %q: %v", raw, err)
		}
		lines = append(lines, line)
	}
	f.logs.Reset()
	return lines
}

func ok(context.Context) error { return nil }

func TestAccessInterceptor(t *testing.T) {
	t.Parallel()
	var seen Principal
	f := newFixture(t, fakeAuthenticator{"good": {Account: "a1", Device: "d1"}},
		fixtureMethod{name: "Public", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok},
		fixtureMethod{name: "Private", access: optionsv1.Access_ACCESS_AUTHENTICATED, handler: func(ctx context.Context) error {
			seen, _ = PrincipalFrom(ctx)
			return nil
		}},
		fixtureMethod{name: "Unmarked", handler: ok},
	)

	for _, tc := range []struct {
		method, token string
		want          connect.Code
	}{
		{"Public", "", 0},
		{"Private", "", connect.CodeUnauthenticated},
		{"Private", "forged", connect.CodeUnauthenticated},
		{"Private", "broken-store", connect.CodeUnavailable},
		{"Private", "good", 0},
		{"Unmarked", "good", connect.CodeInternal},
	} {
		err := f.call(t, tc.method, tc.token)
		if got := connect.CodeOf(err); err != nil && got != tc.want || err == nil && tc.want != 0 {
			t.Errorf("%s with token %q: got %v, want code %v", tc.method, tc.token, err, tc.want)
		}
	}
	if seen != (Principal{Account: "a1", Device: "d1"}) {
		t.Errorf("handler saw principal %+v", seen)
	}
}

func TestClientVersionGate(t *testing.T) {
	t.Parallel()
	f := newFixture(t, fakeAuthenticator{"good": {Account: "a1", Device: "d1"}},
		fixtureMethod{name: "Public", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok},
		fixtureMethod{name: "Private", access: optionsv1.Access_ACCESS_AUTHENTICATED, handler: ok},
	)
	for _, tc := range []struct {
		name, method, token, client string
		want                        connect.Code
	}{
		{"outdated android without a token", "Private", "", "android/0.29.4", connect.CodeFailedPrecondition},
		{"outdated android on a public method", "Public", "", "android/0.29.4", connect.CodeFailedPrecondition},
		{"minor behind", "Public", "", "android/0.9.9", connect.CodeFailedPrecondition},
		{"exactly the minimum", "Public", "", "android/0.30.0", 0},
		{"prerelease of the minimum", "Public", "", "android/0.30.0-rc1", connect.CodeFailedPrecondition},
		{"dev build of the minimum counts as the release", "Public", "", "android/0.30.0-dev+abc1234", 0},
		{"dev build of an older release", "Public", "", "android/0.29.9-dev+abc1234", connect.CodeFailedPrecondition},
		{"prerelease of a newer release", "Public", "", "android/0.31.0-rc1", 0},
		{"newer", "Private", "good", "android/1.0.0", 0},
		{"platform without a minimum", "Public", "", "desktop-linux/0.1.0", 0},
		{"no header", "Public", "", "", 0},
		{"no slash", "Public", "", "android", connect.CodeInvalidArgument},
		{"bad semver", "Public", "", "android/latest", connect.CodeInvalidArgument},
		{"empty platform", "Public", "", "/0.30.0", connect.CodeInvalidArgument},
		{"header over 64 bytes", "Public", "", "android/0.31.0-" + strings.Repeat("x", 64), connect.CodeInvalidArgument},
		{"header of 64 bytes", "Public", "", "android/0.31.0-" + strings.Repeat("x", 64-len("android/0.31.0-")), 0},
	} {
		err := f.callAs(t, tc.method, tc.token, tc.client)
		if got := connect.CodeOf(err); err != nil && got != tc.want || err == nil && tc.want != 0 {
			t.Errorf("%s: got %v, want code %v", tc.name, err, tc.want)
		}
	}
}

func TestClientVersionGateNamesReasonAndMinimum(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil, fixtureMethod{name: "Public", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok})
	err := f.callAs(t, "Public", "", "android/0.29.4")
	var ce *connect.Error
	if !errors.As(err, &ce) || len(ce.Details()) != 1 {
		t.Fatalf("got %v, want one error detail", err)
	}
	msg, uerr := connectproto.UnmarshalErrorDetail(ce.Details()[0])
	if uerr != nil {
		t.Fatal(uerr)
	}
	info, isInfo := msg.(*errdetails.ErrorInfo)
	if !isInfo || info.GetReason() != "upgrade_required" || info.GetMetadata()["minimum_version"] != "0.30.0" {
		t.Fatalf("detail %v, want reason upgrade_required with minimum 0.30.0", msg)
	}
}

func TestAccessInterceptorWithoutAuthenticatorRejects(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil, fixtureMethod{name: "Private", access: optionsv1.Access_ACCESS_AUTHENTICATED, handler: ok})
	if err := f.call(t, "Private", "anything"); connect.CodeOf(err) != connect.CodeUnauthenticated {
		t.Fatalf("got %v, want unauthenticated", err)
	}
}

func TestLogLineOfARefusedCallNamesTheReasonOnly(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil,
		fixtureMethod{name: "Full", access: optionsv1.Access_ACCESS_PUBLIC, handler: func(context.Context) error {
			return ErrorWithReason(connect.CodeResourceExhausted, "the room log is full", errorsv1.ErrorReason_ERROR_REASON_ROOM_LOG_QUOTA, map[string]string{"room": "c0ffee"})
		}},
		fixtureMethod{name: "Missing", access: optionsv1.Access_ACCESS_PUBLIC, handler: func(context.Context) error {
			return connect.NewError(connect.CodeNotFound, "no such thing")
		}},
	)

	_ = f.call(t, "Full", "")
	_ = f.call(t, "Missing", "")

	lines := f.logLines(t)
	if len(lines) != 2 || lines[0]["reason"] != "room_log_quota" || lines[0]["code"] != "resource_exhausted" {
		t.Fatalf("log for the refused calls: %v", lines)
	}
	for _, key := range []string{"error", "message", "room", "metadata"} {
		if value, has := lines[0][key]; has {
			t.Errorf("the line of a refusal has %s=%v", key, value)
		}
	}
	if reason, has := lines[1]["reason"]; has {
		t.Errorf("reason %v for an error without one", reason)
	}
}

func TestLogLineNamesTheClientBuildOfACall(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil, fixtureMethod{name: "Fine", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok})

	_ = f.callAs(t, "Fine", "", "android/0.40.1")
	if lines := f.logLines(t); len(lines) != 1 || lines[0]["client"] != "android/0.40.1" {
		t.Fatalf("log for a call with a client build: %v", lines)
	}

	_ = f.call(t, "Fine", "")
	lines := f.logLines(t)
	if client, has := lines[len(lines)-1]["client"]; has {
		t.Errorf("client %v for a call without the header", client)
	}
}

func TestPanicBecomesInternalAndOneLogLine(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil,
		fixtureMethod{name: "Fine", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok},
		fixtureMethod{name: "Explodes", access: optionsv1.Access_ACCESS_PUBLIC, handler: func(context.Context) error {
			panic("boom")
		}},
	)

	if err := f.call(t, "Fine", ""); err != nil {
		t.Fatal(err)
	}
	lines := f.logLines(t)
	if len(lines) != 1 || lines[0]["msg"] != "rpc_request_handled" || lines[0]["code"] != "ok" ||
		lines[0]["procedure"] != "/fixture.v1.Fixture/Fine" || lines[0]["duration_ms"] != 7.0 {
		t.Fatalf("log for a good call: %v", lines)
	}

	err := f.call(t, "Explodes", "")
	if connect.CodeOf(err) != connect.CodeInternal || strings.Contains(err.Error(), "boom") {
		t.Fatalf("got %v, want internal without the panic text", err)
	}
	lines = f.logLines(t)
	if len(lines) != 1 {
		t.Fatalf("log for a panic: %v", lines)
	}
	logged, _ := lines[0]["error"].(string)
	if lines[0]["level"] != "ERROR" || lines[0]["code"] != "internal" || !strings.Contains(logged, "panic: boom") {
		t.Fatalf("log for a panic: %v", lines)
	}
}

func TestCancelledRequestIsCanceledNotInternalAndNotAnError(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil,
		fixtureMethod{name: "Cancelled", access: optionsv1.Access_ACCESS_PUBLIC, handler: func(context.Context) error {
			return connect.NewError(connect.CodeInternal, "internal error").WithCause(fmt.Errorf("store nonce: add nonce: %w", context.Canceled))
		}},
	)

	err := f.call(t, "Cancelled", "")
	if connect.CodeOf(err) != connect.CodeCanceled {
		t.Fatalf("got %v, want canceled", err)
	}
	lines := f.logLines(t)
	if len(lines) != 1 || lines[0]["level"] != "INFO" || lines[0]["code"] != "canceled" {
		t.Fatalf("log for a cancelled call: %v", lines)
	}
}

func TestServerFaultIsAnErrorAndUnavailableAWarning(t *testing.T) {
	t.Parallel()
	for _, tc := range []struct {
		code  connect.Code
		level string
	}{
		{connect.CodeUnavailable, "WARN"},
		{connect.CodeInternal, "ERROR"},
		{connect.CodeUnknown, "ERROR"},
		{connect.CodeDataLoss, "ERROR"},
		{connect.CodeNotFound, "INFO"},
	} {
		f := newFixture(t, nil, fixtureMethod{name: "Fails", access: optionsv1.Access_ACCESS_PUBLIC, handler: func(context.Context) error {
			return connect.NewError(tc.code, "refused")
		}})
		err := f.call(t, "Fails", "")
		if connect.CodeOf(err) != tc.code {
			t.Fatalf("got %v, want %v", err, tc.code)
		}
		lines := f.logLines(t)
		if len(lines) != 1 || lines[0]["level"] != tc.level {
			t.Errorf("%v: want one %s line, got %v", tc.code, tc.level, lines)
		}
	}
}

func TestCheckAccessPolicies(t *testing.T) {
	t.Parallel()
	f := newFixture(t, nil,
		fixtureMethod{name: "Public", access: optionsv1.Access_ACCESS_PUBLIC, handler: ok},
		fixtureMethod{name: "Unmarked", handler: ok},
	)
	err := CheckAccessPolicies(f.server)
	if err == nil || !strings.Contains(err.Error(), "/fixture.v1.Fixture/Unmarked") || strings.Contains(err.Error(), "Public") {
		t.Fatalf("got %v, want only Unmarked reported", err)
	}
}
