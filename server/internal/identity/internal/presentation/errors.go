package presentation

import (
	"errors"
	"strconv"
	"time"

	"connectrpc.com/connect/v2"

	"github.com/ug3n/Fresence/protocol/go/chain"
	"github.com/ug3n/Fresence/server/internal/identity/internal/application"
	"github.com/ug3n/Fresence/server/internal/identity/internal/domain"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	reasonChainHeadMoved          = "chain_head_moved"
	reasonAccountClosed           = "account_closed"
	reasonDeviceQuota             = "device_quota"
	reasonDeviceTaken             = "device_taken"
	reasonRegistrationRateLimited = "registration_rate_limited"
	reasonProofRequired           = "registration_proof_required"
	reasonProofInvalid            = "registration_proof_invalid"
	reasonIntegrityUnavailable    = "registration_integrity_unavailable"
	reasonSignInRateLimited       = "sign_in_rate_limited"
	reasonAppendRateLimited       = "chain_append_rate_limited"
	reasonReadRateLimited         = "chain_read_rate_limited"
	reasonAccountNotFound         = "account_not_found"
	reasonAccountExists           = "account_exists"
	reasonAccountErased           = "account_erased"
	reasonChainQuota              = "chain_quota"
	reasonKeyPackageInvalid       = "key_package_invalid"
	reasonKeyPackageQuota         = "key_package_quota"
	reasonClaimTooWide            = "claim_too_wide"
	reasonDeviceInactive          = "device_inactive"
	reasonClaimRateLimited        = "key_package_claim_rate_limited"
	reasonRateLimited             = "rate_limited"
	reasonProvisionChannelID      = "provision_channel_invalid"
	reasonProvisionTooLarge       = "provision_message_too_large"
	reasonProvisionQuota          = "provision_quota"
	reasonProvisionRateLimited    = "provision_rate_limited"
	reasonLinkTooLarge            = "link_too_large"
	reasonLastDevice              = "last_device"
	messageUnauthenticated        = "invalid credentials"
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
		return retryAfter("too many key package writes", reasonRateLimited, writes.RetryAfter)
	case errors.As(err, &claims):
		return retryAfter("too many key package claims", reasonClaimRateLimited, claims.RetryAfter)
	case errors.As(err, &provisions):
		return retryAfter("the provisioning relay takes no more for now", reasonProvisionRateLimited, provisions.RetryAfter)
	case errors.As(err, &reads):
		return retryAfter("too many chain reads from this network", reasonReadRateLimited, reads.RetryAfter)
	case errors.As(err, &appends):
		return retryAfter("too many chain links from this network", reasonAppendRateLimited, appends.RetryAfter)
	case errors.As(err, &registration):
		return retryAfter("too many accounts from this network", reasonRegistrationRateLimited, registration.RetryAfter)
	case errors.As(err, &signIn):
		return retryAfter("too many sign-in requests from this network", reasonSignInRateLimited, signIn.RetryAfter)
	}
	return nil
}

func retryAfter(message, reason string, wait time.Duration) error {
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
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a registration proof is required", reasonProofRequired, nil)
	case errors.Is(err, application.ErrProofInvalid):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "the registration proof is not valid", reasonProofInvalid, nil).WithCause(err)
	case errors.As(err, &unavailable):
		meta := map[string]string{"retry_after_ms": strconv.FormatInt(unavailable.RetryAfter.Milliseconds(), 10)}
		return platform.ErrorWithReason(connect.CodeUnavailable, "attestation is unavailable, send a proof of work", reasonIntegrityUnavailable, meta)
	case errors.Is(err, application.ErrAccountNotFound):
		return platform.ErrorWithReason(connect.CodeNotFound, "account not found", reasonAccountNotFound, nil)
	case errors.Is(err, application.ErrAccountClosed):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the account is closed", reasonAccountClosed, nil)
	case errors.Is(err, application.ErrAccountErased):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the account was erased", reasonAccountErased, nil)
	case errors.Is(err, application.ErrAccountExists):
		return platform.ErrorWithReason(connect.CodeAlreadyExists, "account already exists", reasonAccountExists, nil)
	case errors.Is(err, application.ErrInvalidProof):
		return connect.NewError(connect.CodeUnauthenticated, messageUnauthenticated).WithCause(err)
	default:
		return connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
}

func domainRefusal(err error) error {
	switch {
	case errors.Is(err, domain.ErrDeviceQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "device limit reached", reasonDeviceQuota, nil)
	case errors.Is(err, domain.ErrDeviceTaken):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "the device key belongs to another account", reasonDeviceTaken, nil)
	case errors.Is(err, domain.ErrChainQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "chain length limit reached, close the account or revoke a device",
			reasonChainQuota, nil)
	case errors.Is(err, domain.ErrLinkTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the chain link is too large", reasonLinkTooLarge, nil)
	case errors.Is(err, domain.ErrLastDevice):
		return platform.ErrorWithReason(connect.CodeFailedPrecondition, "the last active device cannot be revoked, close the account instead",
			reasonLastDevice, nil)
	}
	return nil
}

func relayRefusal(err error) error {
	switch {
	case errors.Is(err, application.ErrKeyPackageInvalid):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a batch holds 1 to 64 KeyPackages of at most 1280 bytes each", reasonKeyPackageInvalid, nil)
	case errors.Is(err, application.ErrKeyPackageQuota):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "no room for more one-use KeyPackages", reasonKeyPackageQuota, nil)
	case errors.Is(err, application.ErrClaimTooWide):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a claim names at most 16 devices", reasonClaimTooWide, nil)
	case errors.Is(err, application.ErrDeviceInactive):
		return platform.ErrorWithReason(connect.CodePermissionDenied, "the device is not active", reasonDeviceInactive, nil)
	case errors.Is(err, application.ErrProvisionChannelID):
		return platform.ErrorWithReason(connect.CodeInvalidArgument, "a channel id is 16 bytes", reasonProvisionChannelID, nil)
	case errors.Is(err, application.ErrProvisionTooLarge):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "a provisioning message holds 1 byte to 16 KiB", reasonProvisionTooLarge, nil)
	case errors.Is(err, application.ErrProvisionChannelFull):
		return platform.ErrorWithReason(connect.CodeResourceExhausted, "the channel holds its three messages", reasonProvisionQuota, nil)
	}
	return nil
}

func violationError(v *chain.Violation, cause error) error {
	var e *connect.Error
	switch v.Rule {
	case chain.RuleSeq, chain.RulePrev:
		e = platform.ErrorWithReason(connect.CodeAborted, "the chain head moved, sign again on the new head", reasonChainHeadMoved, nil)
	case chain.RuleClosed, chain.RuleEmpty:
		e = platform.ErrorWithReason(connect.CodeFailedPrecondition, "the account accepts no links", reasonAccountClosed, nil)
	case chain.RuleSignerInactive:
		e = platform.ErrorWithReason(connect.CodePermissionDenied, "the signer is not an active device", string(v.Rule), nil)
	case chain.RuleUnknownFeature:
		e = platform.ErrorWithReason(connect.CodeInvalidArgument, "the link requires a feature this server does not know",
			string(v.Rule), map[string]string{"feature": v.Detail})
	case chain.RuleSignature, chain.RuleMalformed, chain.RuleUnknownBody, chain.RuleGenesisFirst, chain.RuleGenesisSigner,
		chain.RuleDeviceKnown, chain.RuleRevokeTarget, chain.RuleCoSig:
		e = platform.ErrorWithReason(connect.CodeInvalidArgument, "the link breaks a chain rule", string(v.Rule), nil)
	default:
		e = connect.NewError(connect.CodeInternal, "internal error")
	}
	return e.WithCause(cause)
}
