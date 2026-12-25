package rooms_test

import (
	"strconv"
	"sync"
	"testing"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/platform"
)

func TestConcurrentCreatesDoNotPassTheRoomLimit(t *testing.T) {
	t.Parallel()
	w := newWorldTuned(t, enforceTiers)
	alice := w.register("alice")

	const calls = 4 * unlinkedRoomLimit
	refused := make(chan error, calls)
	var wg sync.WaitGroup
	start := make(chan struct{})
	for i := range calls {
		wg.Go(func() {
			<-start
			if _, err := w.rooms.CreateGroup(w.as(alice), &roomsv1.CreateGroupRequest{GroupId: groupID("race" + strconv.Itoa(i))}); err != nil {
				refused <- err
			}
		})
	}
	close(start)
	wg.Wait()
	close(refused)

	if got := calls - len(refused); got != unlinkedRoomLimit {
		t.Fatalf("%d rooms created at once, want %d", got, unlinkedRoomLimit)
	}
	for err := range refused {
		expectUnlinked(t, err, platform.LimitRooms)
	}
}
