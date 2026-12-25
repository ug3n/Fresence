package delivery

import (
	"context"
	"time"

	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
)

// Notice is the server owner's message to everybody; the zero value is no notice.
type Notice = application.Notice

// NoticeBoard holds the one notice of the server; the operator command writes it, streams only read it.
type NoticeBoard interface {
	Set(ctx context.Context, text string, lasts time.Duration) (Notice, error)
	Current(ctx context.Context) (Notice, error)
	Clear(ctx context.Context) error
}

// Devices is what delivery needs from identity; cmd wires identity.DeviceDirectory into it.
type Devices interface {
	DeviceActive(ctx context.Context, account, device []byte) (chainSeq uint64, active bool, err error)
}

// Chains is what delivery needs from identity for the chain positions of a cursor; cmd wires
// identity.ChainHeads into it.
type Chains interface {
	ChainHeads(ctx context.Context, accounts [][]byte) (map[string]uint64, error)
}

// Tuning changes the timers of streams in tests; supply a *Tuning to set it.
type Tuning = application.Tuning

// Rooms is what delivery needs from rooms; cmd wires rooms.Directory into it.
type Rooms interface {
	RoomIDs(ctx context.Context, account []byte) ([][]byte, error)
	Members(ctx context.Context, room []byte) ([][]byte, error)
	Peers(ctx context.Context, account []byte) ([][]byte, error)
	IsMember(ctx context.Context, room, account []byte) (bool, error)
	SharesRoom(ctx context.Context, a, b []byte) (bool, error)
}
