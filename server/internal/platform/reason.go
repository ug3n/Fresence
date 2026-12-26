package platform

import (
	"errors"
	"strings"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connectproto"
	"google.golang.org/genproto/googleapis/rpc/errdetails"

	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
)

const errorDomain = "fresence"

func errorReason(err error) string {
	var ce *connect.Error
	if !errors.As(err, &ce) {
		return ""
	}
	for _, detail := range ce.Details() {
		msg, uerr := connectproto.UnmarshalErrorDetail(detail)
		if info, ok := msg.(*errdetails.ErrorInfo); uerr == nil && ok && info.GetDomain() == errorDomain {
			return info.GetReason()
		}
	}
	return ""
}

// WireReason is the string clients compare a refusal by; empty for a value outside the contract.
func WireReason(reason errorsv1.ErrorReason) string {
	name, known := errorsv1.ErrorReason_name[int32(reason)]
	if !known || reason == errorsv1.ErrorReason_ERROR_REASON_UNSPECIFIED {
		return ""
	}
	return strings.ToLower(strings.TrimPrefix(name, "ERROR_REASON_"))
}

// ErrorWithReason is a client-facing error whose ErrorInfo detail carries a stable reason
// for the client to branch on. A value outside the contract adds no detail.
func ErrorWithReason(code connect.Code, message string, reason errorsv1.ErrorReason, metadata map[string]string) *connect.Error {
	err := connect.NewError(code, message)
	wire := WireReason(reason)
	if wire == "" {
		return err
	}
	detail, derr := connectproto.NewErrorDetail(&errdetails.ErrorInfo{Reason: wire, Domain: errorDomain, Metadata: metadata})
	if derr != nil {
		return err.WithCause(derr)
	}
	return err.WithDetail(detail)
}
