package events

import identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"

const (
	SubjectAccountCreated = "events.identity.account_created"
	SubjectChainAppended  = "events.identity.chain_appended"
	SubjectDevicePaired   = "events.identity.device_paired"
	SubjectDeviceRevoked  = "events.identity.device_revoked"
	SubjectAccountGone    = "events.identity.account_gone"
)

type (
	AccountCreated = identityv1.AccountCreated
	ChainAppended  = identityv1.ChainAppended
	DevicePaired   = identityv1.DevicePaired
	DeviceRevoked  = identityv1.DeviceRevoked
	AccountGone    = identityv1.AccountGone
)
