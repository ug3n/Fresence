package events

import roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"

const (
	SubjectRoomCreated       = "events.rooms.room_created"
	SubjectEventAppended     = "events.rooms.event_appended"
	SubjectInviteCreated     = "events.rooms.invite_created"
	SubjectMembershipChanged = "events.rooms.membership_changed"
	SubjectJoinRequested     = "events.rooms.join_requested"
	SubjectRoomDeleted       = "events.rooms.room_deleted"
	SubjectJoinRefused       = "events.rooms.join_refused"
)

type (
	RoomCreated       = roomsv1.RoomCreated
	EventAppended     = roomsv1.EventAppended
	InviteCreated     = roomsv1.InviteCreated
	MembershipChanged = roomsv1.MembershipChanged
	JoinRequested     = roomsv1.JoinRequested
	RoomDeleted       = roomsv1.RoomDeleted
	JoinRefused       = roomsv1.JoinRefused
)
