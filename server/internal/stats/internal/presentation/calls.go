package presentation

import (
	"encoding/hex"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/stats/internal/application"
	"github.com/ug3n/Fresence/server/internal/stats/internal/domain"
)

// Calls records activity from authenticated RPCs.
type Calls struct {
	recorder *application.Recorder
	activity *application.RoomActivity
}

func NewCalls(recorder *application.Recorder, activity *application.RoomActivity) *Calls {
	return &Calls{recorder: recorder, activity: activity}
}

func (c *Calls) Seen(principal platform.Principal) {
	if account, err := hex.DecodeString(principal.Account); err == nil {
		c.recorder.Record(account, domain.KindSeen)
	}
}

func (c *Calls) Succeeded(principal platform.Principal, request any) {
	send, ok := request.(*roomsv1.SendMessageRequest)
	if !ok {
		return
	}
	if account, err := hex.DecodeString(principal.Account); err == nil {
		c.activity.Messaged(send.GetGroupId(), account)
	}
}
