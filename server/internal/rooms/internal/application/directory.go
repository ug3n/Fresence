package application

import (
	"context"
	"fmt"

	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

// Directory answers other contexts about who is routed to which group.
type Directory struct {
	store Store
}

func NewDirectory(store Store) *Directory { return &Directory{store: store} }

func (d *Directory) RoomIDs(ctx context.Context, account []byte) ([][]byte, error) {
	heads, err := d.store.ActiveRoomsOf(ctx, account)
	if err != nil {
		return nil, fmt.Errorf("list rooms: %w", err)
	}
	ids := make([][]byte, len(heads))
	for i, h := range heads {
		ids[i] = h.ID
	}
	return ids, nil
}

func (d *Directory) Members(ctx context.Context, room []byte) ([][]byte, error) {
	out, err := d.store.ActiveAccounts(ctx, room)
	if err != nil {
		return nil, fmt.Errorf("list members: %w", err)
	}
	return out, nil
}

// Peers are the accounts of all rooms of account, itself included when it has a room.
func (d *Directory) Peers(ctx context.Context, account []byte) ([][]byte, error) {
	out, err := d.store.Peers(ctx, account)
	if err != nil {
		return nil, fmt.Errorf("list peers: %w", err)
	}
	return out, nil
}

func (d *Directory) IsMember(ctx context.Context, room, account []byte) (bool, error) {
	ok, err := d.store.IsActive(ctx, room, account)
	if err != nil {
		return false, fmt.Errorf("check membership: %w", err)
	}
	return ok, nil
}

func (d *Directory) SharesRoom(ctx context.Context, a, b []byte) (bool, error) {
	ok, err := d.store.SharesGroup(ctx, a, b)
	if err != nil {
		return false, fmt.Errorf("check shared room: %w", err)
	}
	return ok, nil
}

func (d *Directory) CountRooms(ctx context.Context) (int64, error) {
	n, err := d.store.CountRooms(ctx)
	if err != nil {
		return 0, fmt.Errorf("count rooms: %w", err)
	}
	return n, nil
}

func (d *Directory) IsAccountGroup(group, account []byte) bool {
	return domain.IsAccountGroup(group, account)
}

func (d *Directory) RoomCreator(ctx context.Context, group []byte) ([]byte, bool, error) {
	account, ok, err := d.store.RoomCreator(ctx, group)
	if err != nil {
		return nil, false, fmt.Errorf("room creator: %w", err)
	}
	return account, ok, nil
}
