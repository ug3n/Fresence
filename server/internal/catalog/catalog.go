package catalog

import "github.com/ug3n/Fresence/server/internal/platform"

// Devices is what catalog needs from identity; cmd wires identity.DeviceDirectory into it.
type Devices interface {
	platform.SessionDevices
}
