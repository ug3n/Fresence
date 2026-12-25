package rooms

import (
	"context"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
)

// Directory is what other contexts ask rooms: which accounts are routed to which group, as the commits'
// meta declared them. It is a routing hint, not proof of membership.
type Directory interface {
	RoomIDs(ctx context.Context, account []byte) ([][]byte, error)
	Members(ctx context.Context, room []byte) ([][]byte, error)
	Peers(ctx context.Context, account []byte) ([][]byte, error)
	IsMember(ctx context.Context, room, account []byte) (bool, error)
	SharesRoom(ctx context.Context, a, b []byte) (bool, error)
}

// Devices is what rooms needs from identity to send Welcomes only to devices that exist; cmd wires
// identity.DeviceDirectory into it.
type Devices = application.Devices

// Janitor expires log entries, Welcomes and join requests now; the server also runs it every hour.
type Janitor interface {
	Sweep(ctx context.Context) error
}

// Tuning changes the caps of rooms in tests; supply a *Tuning to set it.
type Tuning = application.Tuning

// Census answers for usage numbers, where an account group is not a room.
type Census interface {
	CountRooms(ctx context.Context) (int64, error)
	// RoomCreator is false for an account group and for an unknown id.
	RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error)
	// IsAccountGroup reports whether group is the account group of the account.
	IsAccountGroup(group, account []byte) bool
}
