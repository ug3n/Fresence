// Package delivery holds the size and limit rules of the delivery context. Content is sealed by MLS and
// carries no signature or key of its own.
package delivery

import protocol "github.com/ug3n/Fresence/protocol/go"

const (
	KeySize        = 32
	NonceSize      = 12
	RoomIDSize     = 32
	MaxBlobBytes   = protocol.DeliveryBlobMaxBytes
	MaxSections    = 16
	MaxMailboxSize = 1 << 20

	MaxMailboxSenderShare = MaxMailboxSize / 4
	MaxRemovedPerCall     = 8

	DeviceIDSize   = 32
	PackSecretSize = 16
	PackIDSize     = 32
)
