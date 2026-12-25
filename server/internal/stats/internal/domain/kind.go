package domain

type Kind string

const (
	KindSeen           Kind = "seen"
	KindAccountCreated Kind = "account_created"
	KindDevicePaired   Kind = "device_paired"
	KindRoomCreated    Kind = "room_created"
	KindRoomJoined     Kind = "room_joined"
	KindInviteCreated  Kind = "invite_created"
	KindCardUpdated    Kind = "card_updated"
	KindMediaUploaded  Kind = "media_uploaded"
)
