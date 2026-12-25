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
	fcmRoundTrip = 50 * time.Millisecond
	quietFor     = 3 * time.Second
	floodFor     = 8 * time.Second
	probeEvery   = 500 * time.Millisecond
	probeGivesUp = time.Minute
	floodMayAdd  = 5 * time.Second
	// Past the 30 s between two pushes, and long enough that the probed device stays under 30 an hour.
	betweenProbes = 2*time.Minute + time.Second
)

type remoteSender struct{ recordingSender }

func (s *remoteSender) Push(ctx context.Context, token string) (bool, error) {
	time.Sleep(fcmRoundTrip)
	return s.recordingSender.Push(ctx, token)
}

func (s *remoteSender) count(token string) int {
	n := 0
	for _, pushed := range s.pushed() {
		if pushed == token {
			n++
		}
	}
	return n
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
	w.setTarget(asleep, "asleep-phone")
	w.runClock()

	wake := func() time.Duration {
		w.clock.Advance(betweenProbes)
		before := sender.count("asleep-phone")
		if err := w.sendSlotted(quiet, w.epochs[string(quiet)], author); err != nil {
			t.Fatal(err)
		}
		sent := time.Now()
		for sender.count("asleep-phone") == before && time.Since(sent) < probeGivesUp {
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

	var calm time.Duration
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
		platformtest.Eventually(t, "the wake queue drained", func() bool { return w.wakeQueue() == 0 })
		handledNow, spentNow, _ := platformtest.Observations(t, w.registry, "fresence_bus_handle_seconds", map[string]string{"consumer": "delivery_group_log_wake"})

		slowest := slices.Max(wakes)
		t.Logf("%s: %d messages, slowest wake %s of %d, %.1f ms per event, %.0f events left at the end",
			phase.name, accepted, slowest.Round(time.Millisecond), len(wakes), 1000*(spentNow-spent)/float64(handledNow-handled), left)
		if !phase.flooding {
			calm = slowest
		} else if slowest > calm+floodMayAdd {
			t.Errorf("%s: a wake of another account waited %s, %s without the flood", phase.name, slowest, calm)
		}
	}
}
