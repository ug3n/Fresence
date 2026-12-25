package media

import (
	"context"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// Devices is what media needs from identity; cmd wires identity.DeviceDirectory into it.
type Devices interface {
	platform.SessionDevices
}

// Members is what media needs from rooms; cmd wires rooms.Directory into it.
type Members interface {
	IsMember(ctx context.Context, room, account []byte) (bool, error)
}

// Janitor deletes expired objects and abandoned uploads now; the server also runs it every minute.
type Janitor interface {
	Sweep(ctx context.Context) error
}

// Census counts for usage numbers.
type Census interface {
	TotalStoredBytes(ctx context.Context) (int64, error)
}
