package platform

import (
	"context"
	"errors"
	"fmt"
	"strings"
	"time"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"

	optionsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/options/v1"
)

var (
	ErrInvalidToken = errors.New("invalid token")
	ErrNoAccess     = errors.New("method has no access option")
)

type Principal struct {
	Account string
	Device  string
	Expires time.Time
}

type Authenticator interface {
	Authenticate(ctx context.Context, token string) (Principal, error)
}

type principalKey struct{}

func PrincipalFrom(ctx context.Context) (Principal, bool) {
	p, ok := ctx.Value(principalKey{}).(Principal)
	return p, ok
}

func AccessOf(spec connect.Spec) optionsv1.Access {
	method, ok := spec.Schema.(protoreflect.MethodDescriptor)
	if !ok {
		return optionsv1.Access_ACCESS_UNSPECIFIED
	}
	access, _ := proto.GetExtension(method.Options(), optionsv1.E_Access).(optionsv1.Access)
	return access
}

func CheckAccessPolicies(server *connect.Server) error {
	var missing []string
	for spec := range server.Specs() {
		if AccessOf(spec) == optionsv1.Access_ACCESS_UNSPECIFIED {
			missing = append(missing, spec.Procedure)
		}
	}
	if len(missing) > 0 {
		return fmt.Errorf("%w: %s", ErrNoAccess, strings.Join(missing, ", "))
	}
	return nil
}

// A nil auth rejects every authenticated method, which is the state until the account context lands.
func AccessInterceptor(auth Authenticator) connect.ServerInterceptor {
	return func(next connect.ServerFunc) connect.ServerFunc {
		return func(ctx context.Context, spec connect.Spec, stream connect.ServerStream) error {
			switch AccessOf(spec) {
			case optionsv1.Access_ACCESS_PUBLIC:
				return next(ctx, spec, stream)
			case optionsv1.Access_ACCESS_AUTHENTICATED:
				token, ok := bearerToken(ctx)
				if !ok || auth == nil {
					return connect.NewError(connect.CodeUnauthenticated, "missing credentials")
				}
				principal, err := auth.Authenticate(ctx, token)
				if errors.Is(err, ErrInvalidToken) {
					return InvalidCredentials()
				}
				if err != nil {
					return connect.NewError(connect.CodeUnavailable, "authentication failed").WithCause(err)
				}
				countBodyAgainst(ctx, principal.Account)
				return next(context.WithValue(ctx, principalKey{}, principal), spec, stream)
			case optionsv1.Access_ACCESS_UNSPECIFIED:
				fallthrough
			default:
				return connect.NewError(connect.CodeInternal, "method has no access policy").
					WithCause(fmt.Errorf("%w: %s", ErrNoAccess, spec.Procedure))
			}
		}
	}
}

func bearerToken(ctx context.Context) (string, bool) {
	info, ok := connect.CallInfoForServerContext(ctx)
	if !ok {
		return "", false
	}
	token, ok := strings.CutPrefix(info.RequestHeader().Get("Authorization"), "Bearer ")
	return token, ok && token != ""
}
