package presentation

import (
	"context"
	"encoding/hex"

	"connectrpc.com/connect/v2"
	"google.golang.org/protobuf/types/known/timestamppb"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1/roomsv1connect"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/application"
	"github.com/ug3n/Fresence/server/internal/rooms/internal/domain"
)

type RoomHandler struct {
	rooms *application.Rooms
}

func (h RoomHandler) CreateGroup(ctx context.Context, req *roomsv1.CreateGroupRequest) (*roomsv1.CreateGroupResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.rooms.CreateGroup(ctx, caller, req.GetGroupId()); err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.CreateGroupResponse{}, nil
}

func (h RoomHandler) SendCommit(ctx context.Context, req *roomsv1.SendCommitRequest) (*roomsv1.SendCommitResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	welcomes := make([]domain.Welcome, len(req.GetWelcomes()))
	for i, w := range req.GetWelcomes() {
		welcomes[i] = domain.Welcome{To: device(w.GetTo()), KeyRef: w.GetKeyPackageRef(), Bytes: w.GetWelcome()}
	}
	meta := domain.Meta{Added: devices(req.GetMeta().GetAdded()), Removed: devices(req.GetMeta().GetRemoved())}
	sent, err := h.rooms.SendCommit(ctx, caller, req.GetGroupId(), req.GetEpoch(), req.GetCommit(), welcomes, meta)
	if err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.SendCommitResponse{Seq: sent.Seq, Epoch: sent.Epoch}, nil
}

func (h RoomHandler) SendMessage(ctx context.Context, req *roomsv1.SendMessageRequest) (*roomsv1.SendMessageResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	seq, err := h.rooms.SendMessage(ctx, caller, req.GetGroupId(), req.GetEpoch(), req.GetMessage(), req.GetSlot(), req.ReadSeq, req.GetQuiet())
	if err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.SendMessageResponse{Seq: seq}, nil
}

func (h RoomHandler) GetLog(ctx context.Context, req *roomsv1.GetLogRequest) (*roomsv1.GetLogResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	log, err := h.rooms.GetLog(ctx, caller, req.GetGroupId(), req.GetAfterSeq())
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*roomsv1.LogEntry, len(log.Entries))
	for i, e := range log.Entries {
		out[i] = &roomsv1.LogEntry{Seq: e.Seq, Epoch: e.Epoch, Kind: entryKind(e.Kind), Message: e.Message, At: timestamppb.New(e.At)}
	}
	return &roomsv1.GetLogResponse{Entries: out, Epoch: log.Head.Epoch, HeadSeq: log.Head.HeadSeq, ExpiredSeq: log.Head.ExpiredSeq}, nil
}

func (h RoomHandler) GetWelcomes(ctx context.Context, _ *roomsv1.GetWelcomesRequest) (*roomsv1.GetWelcomesResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	ws, err := h.rooms.Welcomes(ctx, caller)
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*roomsv1.PendingWelcome, len(ws))
	for i, w := range ws {
		out[i] = &roomsv1.PendingWelcome{Id: w.ID, GroupId: w.Group, KeyPackageRef: w.KeyRef, Welcome: w.Bytes}
	}
	refused, err := h.rooms.Refusals(ctx, caller)
	if err != nil {
		return nil, toConnect(err)
	}
	refusals := make([]*roomsv1.JoinRefusal, len(refused))
	for i, r := range refused {
		refusals[i] = &roomsv1.JoinRefusal{GroupId: r.Group, RequestId: r.Request}
	}
	return &roomsv1.GetWelcomesResponse{Welcomes: out, Refusals: refusals}, nil
}

func (h RoomHandler) AckWelcomes(ctx context.Context, req *roomsv1.AckWelcomesRequest) (*roomsv1.AckWelcomesResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.rooms.AckWelcomes(ctx, caller, req.GetJoinedIds(), req.GetRejectedIds()); err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.AckWelcomesResponse{}, nil
}

func (h RoomHandler) RegisterInvite(ctx context.Context, req *roomsv1.RegisterInviteRequest) (*roomsv1.RegisterInviteResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	expires, err := h.rooms.RegisterInvite(ctx, caller, req.GetGroupId(), req.GetInviteId(), req.GetLifetime().AsDuration())
	if err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.RegisterInviteResponse{ExpiresAt: timestamppb.New(expires)}, nil
}

func (h RoomHandler) RevokeInvite(ctx context.Context, req *roomsv1.RevokeInviteRequest) (*roomsv1.RevokeInviteResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.rooms.RevokeInvite(ctx, caller, req.GetGroupId(), req.GetInviteId()); err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.RevokeInviteResponse{}, nil
}

func (h RoomHandler) RefuseJoin(ctx context.Context, req *roomsv1.RefuseJoinRequest) (*roomsv1.RefuseJoinResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.rooms.RefuseJoin(ctx, caller, req.GetGroupId(), req.GetInviteId(), req.GetRequestId()); err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.RefuseJoinResponse{}, nil
}

func (h RoomHandler) RequestJoin(ctx context.Context, req *roomsv1.RequestJoinRequest) (*roomsv1.RequestJoinResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	err = h.rooms.RequestJoin(ctx, caller, application.JoinRequest{
		Group: req.GetGroupId(), Invite: req.GetInviteId(), Request: req.GetRequestId(),
		JoinerAccount: req.GetJoinerAccountId(), JoinerKey: req.GetJoinerDeviceId(), MAC: req.GetMac(), CopyBroken: req.GetCopyBroken(),
	})
	if err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.RequestJoinResponse{}, nil
}

func (h RoomHandler) ListJoinRequests(ctx context.Context, _ *roomsv1.ListJoinRequestsRequest) (*roomsv1.ListJoinRequestsResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	reqs, err := h.rooms.JoinRequests(ctx, caller)
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*roomsv1.JoinRequest, len(reqs))
	for i, r := range reqs {
		out[i] = &roomsv1.JoinRequest{
			GroupId: r.Group, InviteId: r.Invite, RequestId: r.Request,
			JoinerAccountId: r.JoinerAccount, JoinerDeviceId: r.JoinerKey, Mac: r.MAC, CopyBroken: r.CopyBroken,
		}
	}
	return &roomsv1.ListJoinRequestsResponse{Requests: out}, nil
}

func (h RoomHandler) LeaveGroup(ctx context.Context, req *roomsv1.LeaveGroupRequest) (*roomsv1.LeaveGroupResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	if err := h.rooms.LeaveGroup(ctx, caller, req.GetGroupId()); err != nil {
		return nil, toConnect(err)
	}
	return &roomsv1.LeaveGroupResponse{}, nil
}

func (h RoomHandler) ListRooms(ctx context.Context, _ *roomsv1.ListRoomsRequest) (*roomsv1.ListRoomsResponse, error) {
	caller, err := callerDevice(ctx)
	if err != nil {
		return nil, err
	}
	heads, err := h.rooms.ListRooms(ctx, caller.Account)
	if err != nil {
		return nil, toConnect(err)
	}
	out := make([]*roomsv1.RoomHead, len(heads))
	for i, head := range heads {
		out[i] = &roomsv1.RoomHead{GroupId: head.ID, Epoch: head.Epoch, HeadSeq: head.HeadSeq}
	}
	return &roomsv1.ListRoomsResponse{Rooms: out}, nil
}

func RoomRegistration(rooms *application.Rooms) platform.RPCRegistration {
	return func(s *connect.Server) {
		roomsv1connect.RegisterRoomServiceHandler(s, RoomHandler{rooms: rooms})
	}
}

func callerDevice(ctx context.Context) (domain.Device, error) {
	principal, ok := platform.PrincipalFrom(ctx)
	if !ok {
		return domain.Device{}, connect.NewError(connect.CodeUnauthenticated, messageUnauthorized)
	}
	account, err := hex.DecodeString(principal.Account)
	if err != nil {
		return domain.Device{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	dev, err := hex.DecodeString(principal.Device)
	if err != nil {
		return domain.Device{}, connect.NewError(connect.CodeInternal, "internal error").WithCause(err)
	}
	return domain.Device{Account: account, Device: dev}, nil
}

func device(d *roomsv1.DeviceRef) domain.Device {
	return domain.Device{Account: d.GetAccountId(), Device: d.GetDeviceId()}
}

func devices(ds []*roomsv1.DeviceRef) []domain.Device {
	out := make([]domain.Device, len(ds))
	for i, d := range ds {
		out[i] = device(d)
	}
	return out
}

func entryKind(k domain.Kind) roomsv1.EntryKind {
	switch k {
	case domain.KindApplication:
		return roomsv1.EntryKind_ENTRY_KIND_APPLICATION
	case domain.KindProposal:
		return roomsv1.EntryKind_ENTRY_KIND_PROPOSAL
	case domain.KindCommit:
		return roomsv1.EntryKind_ENTRY_KIND_COMMIT
	default:
		return roomsv1.EntryKind_ENTRY_KIND_UNSPECIFIED
	}
}
