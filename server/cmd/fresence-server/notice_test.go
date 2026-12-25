package main

import (
	"context"
	"io"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"connectrpc.com/connect/v2"
	"go.uber.org/fx"
	"google.golang.org/protobuf/proto"

	protocol "github.com/ug3n/Fresence/protocol/go"
	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
	identityv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/identity"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/rooms"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const testHeartbeat = 100 * time.Millisecond

type noticeServer struct {
	t     *testing.T
	app   *platformtest.TestApp
	board delivery.NoticeBoard
	token string
}

func startNoticeServer(t *testing.T) *noticeServer {
	t.Helper()
	s := &noticeServer{t: t}
	s.app = platformtest.App(
		t,
		identity.Module, rooms.Module, delivery.Module,
		fx.Provide(
			func(d identity.DeviceDirectory) delivery.Devices { return d },
			func(d identity.DeviceDirectory) rooms.Devices { return d },
			func(d rooms.Directory) delivery.Rooms { return d },
			func(c identity.ChainHeads) delivery.Chains { return c },
			func() *delivery.Tuning { return &delivery.Tuning{Heartbeat: testHeartbeat} },
		),
		fx.Populate(&s.board),
	)
	s.token = signedIn(t, s.app)
	return s
}

func signedIn(t *testing.T, app *platformtest.TestApp) string {
	t.Helper()
	accounts := identityv1connect.NewAccountServiceClient(app.Client)
	sessions := identityv1connect.NewSessionServiceClient(app.Client)
	actor := testkit.NewActor(t, "reader")
	if _, err := accounts.CreateAccount(t.Context(), &identityv1.CreateAccountRequest{Genesis: actor.Genesis()}); err != nil {
		t.Fatal(err)
	}
	nonce, err := sessions.Challenge(t.Context(), &identityv1.ChallengeRequest{})
	if err != nil {
		t.Fatal(err)
	}
	proof, err := proto.Marshal(&identityv1.AuthProof{
		DeviceId: actor.Device(), Nonce: nonce.GetNonce(), ServerOrigin: platformtest.Origin, AccountId: actor.Account,
	})
	if err != nil {
		t.Fatal(err)
	}
	session, err := sessions.SignIn(t.Context(), &identityv1.SignInRequest{
		DeviceId: actor.Device(), Proof: proof, Sig: protocol.SignBytes(protocol.ContextAuth, actor.Key, proof),
	})
	if err != nil {
		t.Fatal(err)
	}
	return session.GetToken()
}

func (s *noticeServer) operator(args ...string) string {
	s.t.Helper()
	var out strings.Builder
	if err := runNotice(s.t.Context(), s.board, &out, args); err != nil {
		s.t.Fatal(err)
	}
	return out.String()
}

type noticeStream struct {
	t          *testing.T
	mu         sync.Mutex
	notices    []*deliveryv1.ServerNotice
	heartbeats int
}

func (s *noticeServer) subscribe() *noticeStream {
	s.t.Helper()
	signed, info := connect.NewClientContext(s.t.Context())
	info.RequestHeader().Set("Authorization", "Bearer "+s.token)
	ctx, cancel := context.WithCancel(signed)
	s.t.Cleanup(cancel)
	stream, err := deliveryv1connect.NewDeliveryServiceClient(s.app.Client).Subscribe(ctx, &deliveryv1.SubscribeRequest{})
	if err != nil {
		s.t.Fatal(err)
	}
	got := &noticeStream{t: s.t}
	go func() {
		for {
			msg, err := stream.Receive()
			if err != nil {
				return
			}
			got.mu.Lock()
			if n := msg.GetServerNotice(); n != nil {
				got.notices = append(got.notices, n)
			}
			if msg.GetHeartbeat() != nil {
				got.heartbeats++
			}
			got.mu.Unlock()
		}
	}()
	return got
}

func (s *noticeStream) seen() (notices []*deliveryv1.ServerNotice, heartbeats int) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return slices.Clone(s.notices), s.heartbeats
}

// next waits for the notice number count of the stream, and fails if more than that arrived.
func (s *noticeStream) next(count int) *deliveryv1.ServerNotice {
	s.t.Helper()
	platformtest.Eventually(s.t, "the next notice", func() bool {
		notices, _ := s.seen()
		return len(notices) >= count
	})
	notices, _ := s.seen()
	if len(notices) != count {
		s.t.Fatalf("the stream got %d notices, want %d: %v", len(notices), count, notices)
	}
	return notices[count-1]
}

func (s *noticeStream) staysAt(count int) {
	s.t.Helper()
	_, from := s.seen()
	platformtest.Eventually(s.t, "three more heartbeats", func() bool {
		_, now := s.seen()
		return now >= from+3
	})
	s.next(count)
}

func isEmpty(n *deliveryv1.ServerNotice) bool { return proto.Equal(n, &deliveryv1.ServerNotice{}) }

func TestAConnectedClientFollowsTheNoticeAsTheOperatorSetsChangesAndClearsIt(t *testing.T) {
	t.Parallel()
	s := startNoticeServer(t)
	stream := s.subscribe()
	if first := stream.next(1); !isEmpty(first) {
		t.Fatalf("notice at stream start: %v, want an empty one", first)
	}

	before := time.Now()
	s.operator("set", "48h", "Maintenance on Friday")
	set := stream.next(2)
	if set.GetText() != "Maintenance on Friday" || len(set.GetId()) == 0 {
		t.Fatalf("after set: %v", set)
	}
	if lasts := set.GetEndsAt().AsTime().Sub(set.GetSentAt().AsTime()); lasts != 48*time.Hour {
		t.Fatalf("the notice lasts %s, want 48h", lasts)
	}
	if sent := set.GetSentAt().AsTime(); sent.Before(before.Add(-time.Second)) || sent.After(time.Now().Add(time.Second)) {
		t.Fatalf("sent at %s, set at %s", sent, before)
	}
	stream.staysAt(2)

	s.operator("set", "1h", "Moved to Saturday")
	if changed := stream.next(3); changed.GetText() != "Moved to Saturday" || string(changed.GetId()) == string(set.GetId()) {
		t.Fatalf("after change: %v, want the new text under a new id", changed)
	}
	if shown := s.operator(); !strings.HasPrefix(shown, "Moved to Saturday\nsent ") {
		t.Fatalf("show: %q", shown)
	}

	s.operator("clear")
	if cleared := stream.next(4); !isEmpty(cleared) {
		t.Fatalf("after clear: %v, want an empty one", cleared)
	}
	if shown := s.operator(); shown != "no notice\n" {
		t.Fatalf("show after clear: %q", shown)
	}
	stream.staysAt(4)
}

func TestAStreamOpenedLaterStartsWithTheLiveNotice(t *testing.T) {
	t.Parallel()
	s := startNoticeServer(t)
	s.operator("set", "1h", "  Maintenance on Friday\n")
	stream := s.subscribe()
	if first := stream.next(1); first.GetText() != "Maintenance on Friday" {
		t.Fatalf("notice at stream start: %v", first)
	}
	stream.staysAt(1)
}

func TestAnExpiredNoticeIsNeverSent(t *testing.T) {
	t.Parallel()
	s := startNoticeServer(t)
	s.operator("set", "1ms", "Too late to read")
	time.Sleep(10 * time.Millisecond)

	if shown := s.operator(); shown != "no notice\n" {
		t.Fatalf("show after the end: %q", shown)
	}
	stream := s.subscribe()
	if first := stream.next(1); !isEmpty(first) {
		t.Fatalf("notice at stream start: %v, want an empty one", first)
	}
	stream.staysAt(1)
}

func TestANoticeThatEndsOnAnOpenStreamIsWithdrawn(t *testing.T) {
	t.Parallel()
	s := startNoticeServer(t)
	s.operator("set", "3s", "Back in a moment")
	stream := s.subscribe()
	if first := stream.next(1); first.GetText() != "Back in a moment" {
		t.Fatalf("notice at stream start: %v", first)
	}
	if ended := stream.next(2); !isEmpty(ended) {
		t.Fatalf("after the end: %v, want an empty one", ended)
	}
}

func TestANoticeIsLimitedTo280CharactersAndNeedsAPositiveDuration(t *testing.T) {
	t.Parallel()
	s := startNoticeServer(t)
	longest := strings.Repeat("ю", 280)
	s.operator("set", "1h", longest)

	for _, args := range [][]string{
		{"set", "1h", longest + "ю"},
		{"set", "1h", "   "},
		{"set", "1h", "\xff"},
		{"set", "-1h", "text"},
		{"set", "tomorrow", "text"},
		{"set", "1h"},
		{"set", "1h", "two", "words"},
		{"remove"},
	} {
		if err := runNotice(t.Context(), s.board, io.Discard, args); err == nil {
			t.Errorf("notice %q was accepted", args)
		}
	}
	if first := s.subscribe().next(1); first.GetText() != longest {
		t.Fatalf("a refused command changed the notice: %v", first)
	}
}
