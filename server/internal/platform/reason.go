package platform

import (
	"errors"

	"connectrpc.com/connect/v2"
	"connectrpc.com/connect/v2/connectproto"
	"google.golang.org/genproto/googleapis/rpc/errdetails"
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

// ErrorWithReason is a client-facing error whose ErrorInfo detail carries a stable reason
// for the client to branch on.
func ErrorWithReason(code connect.Code, message, reason string, metadata map[string]string) *connect.Error {
	err := connect.NewError(code, message)
	detail, derr := connectproto.NewErrorDetail(&errdetails.ErrorInfo{Reason: reason, Domain: errorDomain, Metadata: metadata})
	if derr != nil {
		return err.WithCause(derr)
	}
	return err.WithDetail(detail)
}
