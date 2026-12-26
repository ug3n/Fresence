package presentation

import (
	"errors"
	"strconv"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/protocol/go/chain"
	errorsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/errors/v1"
	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	messageUnauthenticated = "invalid credentials"
)

func rateLimited(err error) error {
	var registration application.RegistrationRateLimitedError
	var signIn application.SignInRateLimitedError
	var appends application.AppendRateLimitedError
	var reads application.ChainReadRateLimitedError
	var claims application.ClaimRateLimitedError
	var provisions application.ProvisionRateLimitedError
	var writes application.KeyPackageRateLimitedError
	switch {
	case errors.As(err, &writes):
		return retryAfter("too many key package writes", errorsv1.ErrorReason_ERROR_REASON_RATE_LIMITED, writes.RetryAfter)
	case errors.As(err, &claims):
		return retryAfter("too many key package claims", errorsv1.ErrorReason_ERROR_REASON_KEY_PACKAGE_CLAIM_RATE_LIMITED, claims.RetryAfter)
	case errors.As(err, &provisions):
		return retryAfter("the provisioning relay takes no more for now", errorsv1.ErrorReason_ERROR_REASON_PROVISION_RATE_LIMITED, provisions.RetryAfter)
	case errors.As(err, &reads):
		return retryAfter("too many chain reads from this network", errorsv1.ErrorReason_ERROR_REASON_CHAIN_READ_RATE_LIMITED, reads.RetryAfter)
	case errors.As(err, &appends):
		return retryAfter("too many chain links from this network", errorsv1.ErrorReason_ERROR_REASON_CHAIN_APPEND_RATE_LIMITED, appends.RetryAfter)
	case errors.As(err, &registration):
		return retryAfter("too many accounts from this network", errorsv1.ErrorReason_ERROR_REASON_REGISTRATION_RATE_LIMITED, registration.RetryAfter)
	case errors.As(err, &signIn):
		return retryAfter("too many sign-in requests from this network", errorsv1.ErrorReason_ERROR_REASON_SIGN_IN_RATE_LIMITED, signIn.RetryAfter)
	}
	return nil
}

func retryAfter(message string, reason errorsv1.ErrorReason, wait time.Duration) error {
	meta := map[string]string{"retry_after_ms": strconv.FormatInt(wait.Milliseconds(), 10)}
	return platform.ErrorWithReason(connect.CodeResourceExhausted, message, reason, meta)
}

// toConnect maps use case errors to what a client may see; the cause stays in the log.
func toConnect(err error) error {
	if unlinked, ok := errors.AsType[platform.UnlinkedError](err); ok {
		return unlinked.Connect()
	}
	var violation *chain.Violation
	var unavailable application.IntegrityUnavailableError
	if limited := rateLimited(err); limited != nil {
		return limited
	}
	if refused := domainRefusal(err); refused != nil {
		return refused
	}
	if refused := relayRefusal(err); refused != nil {
		return refused
	}
	switch {
	case errors.As(err, &violation):
		return violationError(violation, err)
	case errors.Is(err, application.ErrProofRequired):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a registration proof is required", errorsv1.ErrorReason_ERROR_REASON_REGISTRATION_PROOF_REQUIRED, nil)
	case errors.Is(err, application.ErrProofInvalid):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "the registration proof is not valid", errorsv1.ErrorReason_ERROR_REASON_REGISTRATION_PROOF_INVALID, nil).WithCause(err)
	case errors.As(err, &unavailable):
		meta := map[string]string{"retry_after_ms": strconv.FormatInt(unavailable.RetryAfter.Milliseconds(), 10)}
		return platform.ErrorWithReason(connect.CodeUnavailable, "attestation is unavailable, send a proof of work", errorsv1.ErrorReason_ERROR_REASON_REGISTRATION_INTEGRITY_UNAVAILABLE, meta)
	case errors.Is(err, application.ErrAccountNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "account not found", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_NOT_FOUND, nil)
	case errors.Is(err, application.ErrAccountClosed):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the account is closed", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_CLOSED, nil)
	case errors.Is(err, application.ErrAccountErased):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the account was erased", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_ERASED, nil)
	case errors.Is(err, application.ErrAccountExists):
		return platform.ErrorWithReason(connect.CodeAlreadyExists, "account already exists", errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_EXISTS, nil)
	case errors.Is(err, application.ErrInvalidProof):
		return connect.NewError(connect.CodeUnauthenticated, messageUnauthenticated).WithCause(err)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}

func domainRefusal(err error) error {
	switch {
	case errors.Is(err, domain.ErrDeviceQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "device limit reached", errorsv1.ErrorReason_ERROR_REASON_DEVICE_QUOTA, nil)
	case errors.Is(err, domain.ErrDeviceTaken):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "the device key belongs to another account", errorsv1.ErrorReason_ERROR_REASON_DEVICE_TAKEN, nil)
	case errors.Is(err, domain.ErrChainQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "chain length limit reached, close the account or revoke a device",
			errorsv1.ErrorReason_ERROR_REASON_CHAIN_QUOTA, nil)
	case errors.Is(err, domain.ErrLinkTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the chain link is too large", errorsv1.ErrorReason_ERROR_REASON_LINK_TOO_LARGE, nil)
	case errors.Is(err, domain.ErrLastDevice):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the last active device cannot be revoked, close the account instead",
			errorsv1.ErrorReason_ERROR_REASON_LAST_DEVICE, nil)
	}
	return nil
}

func relayRefusal(err error) error {
	switch {
	case errors.Is(err, application.ErrKeyPackageInvalid):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a batch holds 1 to 64 KeyPackages of at most 1280 bytes each", errorsv1.ErrorReason_ERROR_REASON_KEY_PACKAGE_INVALID, nil)
	case errors.Is(err, application.ErrKeyPackageQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "no room for more one-use KeyPackages", errorsv1.ErrorReason_ERROR_REASON_KEY_PACKAGE_QUOTA, nil)
	case errors.Is(err, application.ErrClaimTooWide):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a claim names at most 16 devices", errorsv1.ErrorReason_ERROR_REASON_CLAIM_TOO_WIDE, nil)
	case errors.Is(err, application.ErrDeviceInactive):
		return platform.ErrorWithReason(connect.CodePermissionDenied, "the device is not active", errorsv1.ErrorReason_ERROR_REASON_DEVICE_INACTIVE, nil)
	case errors.Is(err, application.ErrProvisionChannelID):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a channel id is 16 bytes", errorsv1.ErrorReason_ERROR_REASON_PROVISION_CHANNEL_INVALID, nil)
	case errors.Is(err, application.ErrProvisionTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "a provisioning message holds 1 byte to 16 KiB", errorsv1.ErrorReason_ERROR_REASON_PROVISION_MESSAGE_TOO_LARGE, nil)
	case errors.Is(err, application.ErrProvisionChannelFull):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the channel holds its three messages", errorsv1.ErrorReason_ERROR_REASON_PROVISION_QUOTA, nil)
	}
	return nil
}

var ruleReasons = map[chain.Rule]errorsv1.ErrorReason{
	chain.RuleSeq:            errorsv1.ErrorReason_ERROR_REASON_CHAIN_HEAD_MOVED,
	chain.RulePrev:           errorsv1.ErrorReason_ERROR_REASON_CHAIN_HEAD_MOVED,
	chain.RuleClosed:         errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_CLOSED,
	chain.RuleEmpty:          errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_CLOSED,
	chain.RuleSignerInactive: errorsv1.ErrorReason_ERROR_REASON_SIGNER_INACTIVE,
	chain.RuleUnknownFeature: errorsv1.ErrorReason_ERROR_REASON_UNKNOWN_FEATURE,
	chain.RuleSignature:      errorsv1.ErrorReason_ERROR_REASON_SIGNATURE,
	chain.RuleMalformed:      errorsv1.ErrorReason_ERROR_REASON_MALFORMED,
	chain.RuleUnknownBody:    errorsv1.ErrorReason_ERROR_REASON_UNKNOWN_BODY,
	chain.RuleGenesisFirst:   errorsv1.ErrorReason_ERROR_REASON_GENESIS_FIRST,
	chain.RuleGenesisSigner:  errorsv1.ErrorReason_ERROR_REASON_GENESIS_SIGNER,
	chain.RuleDeviceKnown:    errorsv1.ErrorReason_ERROR_REASON_DEVICE_KNOWN,
	chain.RuleRevokeTarget:   errorsv1.ErrorReason_ERROR_REASON_REVOKE_TARGET,
	chain.RuleCoSig:          errorsv1.ErrorReason_ERROR_REASON_CO_SIG,
}

func violationError(v *chain.Violation, cause error) error {
	code, message := connect.CodeInvalidArgument, "the link breaks a chain rule"
	var metadata map[string]string
	reason, known := ruleReasons[v.Rule]
	switch {
	case !known:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(cause)
	case reason == errorsv1.ErrorReason_ERROR_REASON_CHAIN_HEAD_MOVED:
		code, message = connect.CodeAborted, "the chain head moved, sign again on the new head"
	case reason == errorsv1.ErrorReason_ERROR_REASON_ACCOUNT_CLOSED:
		code, message = connect.CodeFailedPrecondition, "the account accepts no links"
	case reason == errorsv1.ErrorReason_ERROR_REASON_SIGNER_INACTIVE:
		code, message = connect.CodePermissionDenied, "the signer is not an active device"
	case reason == errorsv1.ErrorReason_ERROR_REASON_UNKNOWN_FEATURE:
		message = "the link requires a feature this server does not know"
		metadata = map[string]string{"feature": v.Detail}
	}
	return platform.ErrorWithReason(code, message, reason, metadata).WithCause(cause)
}
