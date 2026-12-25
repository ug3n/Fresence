package application

import (
	"context"
	"fmt"
	"time"

	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
)

// RoomActivity records what accounts did with rooms; what rooms does not call a room is left out.
type RoomActivity struct {
	recorder *Recorder
	rooms    Rooms
}

func NewRoomActivity(recorder *Recorder, rooms Rooms) *RoomActivity {
	return &RoomActivity{recorder: recorder, rooms: rooms}
}

func (a *RoomActivity) Created(ctx context.Context, group []byte, at time.Time) error {
	creator, isRoom, err := a.rooms.RoomCreator(ctx, group)
	if err != nil {
		return fmt.Errorf("created room: %w", err)
	}
	if isRoom {
		a.recorder.RecordAt(creator, domain.KindRoomCreated, at)
	}
	return nil
}

// Messaged takes a message account sent to group as a card update.
func (a *RoomActivity) Messaged(group, account []byte) {
	if !a.rooms.IsAccountGroup(group, account) {
		a.recorder.Record(account, domain.KindCardUpdated)
	}
}

func (a *RoomActivity) Joined(ctx context.Context, group, account []byte, at time.Time) error {
	_, isRoom, err := a.rooms.RoomCreator(ctx, group)
	if err != nil {
		return fmt.Errorf("joined room: %w", err)
	}
	if isRoom {
		a.recorder.RecordAt(account, domain.KindRoomJoined, at)
	}
	return nil
}
