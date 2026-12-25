package presentation

import (
	"bytes"
	"context"
	"fmt"

	"google.golang.org/protobuf/types/known/timestamppb"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/server/internal/delivery/internal/application"
)

type send = func(*deliveryv1.SubscribeResponse) error

// withNotice follows the first frame of a stream with the notice, and a heartbeat with it when it changed.
func (h Handler) withNotice(ctx context.Context, next send) send {
	var sentID []byte
	sent := false
	return func(msg *deliveryv1.SubscribeResponse) error {
		if err := next(msg); err != nil {
			return err
		}
		if sent && msg.GetHeartbeat() == nil {
			return nil
		}
		notice, known := h.notices.Cached(ctx)
		if !known || sent && bytes.Equal(notice.ID, sentID) {
			return nil
		}
		if err := next(noticeMessage(notice)); err != nil {
			return fmt.Errorf("send server notice: %w", err)
		}
		sentID, sent = notice.ID, true
		return nil
	}
}

func noticeMessage(n application.Notice) *deliveryv1.SubscribeResponse {
	out := &deliveryv1.ServerNotice{}
	if len(n.ID) > 0 {
		out = &deliveryv1.ServerNotice{Id: n.ID, Text: n.Text, SentAt: timestamppb.New(n.SentAt), EndsAt: timestamppb.New(n.EndsAt)}
	}
	return &deliveryv1.SubscribeResponse{Body: &deliveryv1.SubscribeResponse_ServerNotice{ServerNotice: out}}
}
