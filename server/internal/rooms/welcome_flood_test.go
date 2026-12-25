package rooms_test

import (
	"fmt"
	"sync"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

func TestRefusedCommitsOfOneAccountDoNotStopTheServerForOthers(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, mallory := w.register("anna"), w.register("mallory")
	group := w.newGroup(mallory, "room")
	w.clock.Advance(10 * time.Second)
	nobody := testkit.NewActor(t, "nobody")
	nobodyRef := &roomsv1.DeviceRef{AccountId: nobody.Account, DeviceId: nobody.Device()}
	const calls, recipients = 30, 4000
	req := &roomsv1.SendCommitRequest{
		GroupId: group, Commit: privateMessage(group, 0, mls.ContentCommit),
		Meta: &roomsv1.Meta{Added: []*roomsv1.DeviceRef{mallory.ref(), nobodyRef}},
	}
	for range recipients {
		req.Welcomes = append(req.Welcomes, &roomsv1.WelcomeSend{To: mallory.ref(), KeyPackageRef: []byte("k"), Welcome: []byte("w")})
	}
	req.Welcomes = append(req.Welcomes, &roomsv1.WelcomeSend{To: nobodyRef, KeyPackageRef: []byte("k"), Welcome: []byte("w")})

	var flood sync.WaitGroup
	var mu sync.Mutex
	answers := map[string]int{}
	begun := time.Now()
	for range calls {
		flood.Go(func() {
			_, err := w.rooms.SendCommit(w.as(mallory), req)
			mu.Lock()
			defer mu.Unlock()
			answers[fmt.Sprint(err)]++
		})
	}
	time.Sleep(time.Second)
	start := time.Now()
	_, err := w.rooms.ListRooms(w.as(anna), &roomsv1.ListRoomsRequest{})
	took := time.Since(start)
	flood.Wait()

	t.Logf("%d calls of %d bytes from 1 account took %s: %v", calls, proto.Size(req), time.Since(begun).Round(time.Millisecond), answers)
	if err != nil || took > 5*time.Second {
		t.Fatalf("the room list of another account took %s and answered %v, want under 5s", took, err)
	}
}

func TestRefusedCommitsRunIntoTheRateLimit(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	mallory := w.register("mallory")
	group := w.newGroup(mallory, "room")
	nobody := testkit.NewActor(t, "nobody")
	req := &roomsv1.SendCommitRequest{
		GroupId: group, Commit: privateMessage(group, 0, mls.ContentCommit),
		Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{{AccountId: nobody.Account, DeviceId: nobody.Device()}}},
		Welcomes: []*roomsv1.WelcomeSend{{To: &roomsv1.DeviceRef{AccountId: nobody.Account, DeviceId: nobody.Device()}, KeyPackageRef: []byte("k"), Welcome: []byte("w")}},
	}
	var err error
	for range 101 {
		_, err = w.rooms.SendCommit(w.as(mallory), req)
	}
	wantRetryAfter(t, err)
}

func TestAMemberIsRemovedFromFiftyRoomsInARow(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	anna, bob := w.register("anna"), w.register("bob")
	groups := make([][]byte, 50)
	for i := range groups {
		groups[i] = w.newGroup(anna, fmt.Sprintf("room %d", i))
		w.mustCommit(anna, groups[i], 0, []*person{bob}, nil)
	}
	w.clock.Advance(2 * time.Second)

	for i, group := range groups {
		if _, err := w.commitNow(anna, group, 1, nil, []*person{bob}); err != nil {
			t.Fatalf("removal from room %d: %v", i, err)
		}
	}
}
