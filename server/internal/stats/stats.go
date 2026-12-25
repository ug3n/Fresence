package stats

import "context"

// Accounts is what stats needs from identity; cmd wires identity.Census into it.
type Accounts interface {
	Accounts(ctx context.Context) (int64, error)
}

// Rooms is what stats needs from rooms; cmd wires rooms.Census into it.
type Rooms interface {
	CountRooms(ctx context.Context) (int64, error)
	RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error)
	IsAccountGroup(group, account []byte) bool
}

// Media is what stats needs from media; cmd wires media.Census into it.
type Media interface {
	TotalStoredBytes(ctx context.Context) (int64, error)
}

// Tuning changes the activity queue of a replica; supplied with fx.Supply(&stats.Tuning{...}), the zero value is the production setting.
type Tuning struct {
	QueueSize int
}

// Rollup computes the daily stats now; the server also runs it at start and every hour.
type Rollup interface {
	Run(ctx context.Context) error
}
