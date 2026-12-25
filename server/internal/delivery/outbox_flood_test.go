package delivery_test

import (
	"bytes"
	"context"
	"fmt"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"go.uber.org/fx"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/server/internal/delivery"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
	"github.com/ug3n/Fresence/server/internal/testkit"
)

const (
	floodDevices = 10
	probedToken  = "asleep-phone"
	fcmRoundTrip = 50 * time.Millisecond
	quietFor     = 3 * time.Second
	floodFor     = 8 * time.Second
	probeEvery   = 500 * time.Millisecond
	probeGivesUp = time.Minute
	stuckAfter   = 15 * time.Second
	// Past the 30 s between two pushes, and long enough that the probed device stays under 30 an hour.
	betweenProbes = 2*time.Minute + time.Second
)

type remoteSender struct{ recordingSender }

func (s *remoteSender) Push(ctx context.Context, token string) (bool, error) {
	time.Sleep(fcmRoundTrip)
	return s.recordingSender.Push(ctx, token)
}

func (s *remoteSender) counts() (probed, flooder int) {
	for _, token := range s.pushed() {
		if token == probedToken {
			probed++
		} else {
			flooder++
		}
	}
	return probed, flooder
}

func (w *world) runClock() {
	last := time.Now()
	go func() {
		for w.t.Context().Err() == nil {
			time.Sleep(2 * time.Millisecond)
			now := time.Now()
			w.clock.Advance(now.Sub(last))
			last = now
		}
	}()
}

func (w *world) sendSlotted(group []byte, epoch uint64, from *person) error {
	_, err := w.rooms.SendMessage(w.as(from), &roomsv1.SendMessageRequest{
		GroupId: group, Epoch: epoch, Message: testkit.MLSMessage(group, epoch, testkit.ContentApplication), Slot: bytes.Repeat([]byte{1}, 16),
	})
	return err //nolint:wrapcheck // the test reads the connect error
}

type flood struct {
	stop     context.CancelFunc
	done     sync.WaitGroup
	accepted atomic.Int64
}

func (w *world) flood(group []byte, devices []*person, alongside func(ctx context.Context, device int)) *flood {
	ctx, cancel := context.WithCancel(w.t.Context())
	f := &flood{stop: cancel}
	epoch := w.epochs[string(group)]
	for i, d := range devices {
		f.done.Go(func() {
			for ctx.Err() == nil {
				if err := w.sendSlotted(group, epoch, d); err != nil {
					time.Sleep(20 * time.Millisecond)
					continue
				}
				f.accepted.Add(1)
			}
		})
		if alongside != nil {
			f.done.Go(func() {
				for ctx.Err() == nil {
					alongside(ctx, i)
				}
			})
		}
	}
	return f
}

func (w *world) wakeQueue() float64 {
	backlog, _ := platformtest.Sample(w.t, w.registry, "fresence_bus_backlog", map[string]string{"consumer": "delivery_group_log_wake"})
	pending, _ := platformtest.Sample(w.t, w.registry, "fresence_outbox_pending", map[string]string{})
	return backlog + pending
}

func (w *world) drainWakeQueue() {
	w.t.Helper()
	left, movedAt := w.wakeQueue(), time.Now()
	for left > 0 {
		if time.Since(movedAt) > stuckAfter {
			w.t.Fatalf("the wake queue stands at %.0f events for %s", left, stuckAfter)
		}
		time.Sleep(20 * time.Millisecond)
		if now := w.wakeQueue(); now < left {
			left, movedAt = now, time.Now()
		}
	}
}

//nolint:paralleltest // it measures how long a wake takes, and its flood would slow the tests beside it
func TestAFloodOfOneAccountDoesNotHoldBackTheWakesOfOthers(t *testing.T) {
	sender := &remoteSender{}
	w := startWorld(t, false, fx.Provide(func() delivery.PushSender { return sender }))
	flooder := w.register("flooder")
	loud := w.newGroup(flooder, "loud")
	devices := []*person{flooder}
	for len(devices) < floodDevices {
		d := w.sibling(flooder)
		w.add(loud, flooder, d)
		devices = append(devices, d)
	}
	author, asleep := w.register("author"), w.register("asleep")
	quiet := w.newGroup(author, "quiet")
	w.add(quiet, author, asleep)
	w.setTarget(asleep, probedToken)
	w.runClock()

	wake := func() time.Duration {
		w.clock.Advance(betweenProbes)
		before, _ := sender.counts()
		if err := w.sendSlotted(quiet, w.epochs[string(quiet)], author); err != nil {
			t.Fatal(err)
		}
		sent := time.Now()
		for time.Since(sent) < probeGivesUp {
			if now, _ := sender.counts(); now > before {
				break
			}
			time.Sleep(2 * time.Millisecond)
		}
		return time.Since(sent)
	}
	renewTarget := func(ctx context.Context, i int) {
		_, _ = w.delivery.ClearPushTarget(w.as(devices[i]), &deliveryv1.ClearPushTargetRequest{})
		_, _ = w.delivery.SetPushTarget(w.as(devices[i]), &deliveryv1.SetPushTargetRequest{
			Provider: deliveryv1.PushProvider_PUSH_PROVIDER_FCM, Token: fmt.Sprintf("flooder-%d", i),
		})
		select {
		case <-ctx.Done():
		case <-time.After(20 * time.Millisecond):
		}
	}

	for _, phase := range []struct {
		name      string
		lasts     time.Duration
		targets   bool
		flooding  bool
		alongside func(ctx context.Context, device int)
	}{
		{name: "quiet", lasts: quietFor},
		{name: "messages, 10 targets", lasts: floodFor, targets: true, flooding: true},
		{name: "messages, targets cleared and set again", lasts: floodFor, flooding: true, alongside: renewTarget},
	} {
		if phase.targets {
			for i, d := range devices {
				w.setTarget(d, fmt.Sprintf("flooder-%d", i))
			}
		}
		handled, spent, _ := platformtest.Observations(t, w.registry, "fresence_bus_handle_seconds", map[string]string{"consumer": "delivery_group_log_wake"})
		_, pushedBefore := sender.counts()
		var f *flood
		if phase.flooding {
			f = w.flood(loud, devices, phase.alongside)
		}
		var wakes []time.Duration
		for started := time.Now(); time.Since(started) < phase.lasts; {
			next := time.Now().Add(probeEvery)
			wakes = append(wakes, wake())
			time.Sleep(time.Until(next))
		}
		var accepted int64
		if f != nil {
			f.stop()
			f.done.Wait()
			accepted = f.accepted.Load()
		}
		left := w.wakeQueue()
		w.drainWakeQueue()
		handledNow, spentNow, _ := platformtest.Observations(t, w.registry, "fresence_bus_handle_seconds", map[string]string{"consumer": "delivery_group_log_wake"})

		// The consumer waits for FCM on every push, so the flooder holds the others back by the pushes it gets.
		// The wait itself depends on the speed of the machine. Each probe moves the clock past the pause between
		// two pushes, which allows every device of the flooder one more.
		_, pushed := sender.counts()
		pushes := pushed - pushedBefore
		allowed := floodDevices * (len(wakes) + 1)
		t.Logf("%s: %d messages, %d pushes to the flooder of %d allowed, slowest wake %s of %d, %.1f ms per event, %.0f events left at the end",
			phase.name, accepted, pushes, allowed, slices.Max(wakes).Round(time.Millisecond), len(wakes),
			1000*(spentNow-spent)/float64(handledNow-handled), left)
		if pushes > allowed {
			t.Errorf("%s: the flooder got %d pushes, its devices may get %d", phase.name, pushes, allowed)
		}
	}
}
