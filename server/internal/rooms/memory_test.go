package rooms_test

import (
	"fmt"
	"net"
	"runtime"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
	"github.com/ug3n/Fresence/protocol/go/mls"
	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	stalledReaders      = 200
	unaryDeadline       = 4 * time.Second
	allowedHeapMiB      = 256
	welcomesOfOneSender = 8
)

func repeat(p *person, n int) []*person {
	out := make([]*person, n)
	for i := range out {
		out[i] = p
	}
	return out
}

func tuneStalledReaders(c *platform.Config) {
	c.DBMaxConns = 24
	c.UnaryTimeout = unaryDeadline
}

// commitLarge sends one commit per device of to, each adding it with a large Welcome, from epoch on.
func (w *world) commitLarge(p *person, group []byte, epoch uint64, to []*person) error {
	w.t.Helper()
	for i, d := range to {
		w.clock.Advance(2 * time.Second)
		at := epoch + uint64(i)
		_, err := w.rooms.SendCommit(w.as(p), &roomsv1.SendCommitRequest{
			GroupId: group, Epoch: at, Commit: privateMessage(group, at, mls.ContentCommit),
			Meta:     &roomsv1.Meta{Added: []*roomsv1.DeviceRef{d.ref()}},
			Welcomes: []*roomsv1.WelcomeSend{{To: d.ref(), KeyPackageRef: fmt.Appendf(nil, "kp-%d", i), Welcome: make([]byte, largeMessageBytes)}},
		})
		if err != nil {
			return err
		}
	}
	return nil
}

func (w *world) callAndNeverRead(p *person, method string, req proto.Message, readers int) []net.Conn {
	w.t.Helper()
	body, err := proto.Marshal(req)
	if err != nil {
		w.t.Fatal(err)
	}
	conns := make([]net.Conn, readers)
	for i := range conns {
		conn, err := new(net.Dialer).DialContext(w.t.Context(), "tcp", strings.TrimPrefix(w.app.ListenURL, "http://"))
		if err != nil {
			w.t.Fatal(err)
		}
		w.t.Cleanup(func() { _ = conn.Close() })
		tcp, ok := conn.(*net.TCPConn)
		if !ok {
			w.t.Fatalf("%T is not a TCP connection", conn)
		}
		if err := tcp.SetReadBuffer(4096); err != nil {
			w.t.Fatal(err)
		}
		if _, err := fmt.Fprintf(conn, "POST /fresence.rooms.v1.RoomService/%s HTTP/1.1\r\nHost: stand\r\nAuthorization: Bearer %s\r\nContent-Type: application/proto\r\nConnect-Protocol-Version: 1\r\nContent-Length: %d\r\n\r\n%s", method, p.token, len(body), body); err != nil {
			w.t.Fatal(err)
		}
		conns[i] = conn
	}
	return conns
}

func liveHeapMiB() uint64 {
	runtime.GC()
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	return m.HeapAlloc >> 20
}

func watchHeapPeak(t *testing.T) *atomic.Uint64 {
	t.Helper()
	peak := &atomic.Uint64{}
	go func() {
		for t.Context().Err() == nil {
			var m runtime.MemStats
			runtime.ReadMemStats(&m)
			peak.Store(max(peak.Load(), m.HeapAlloc>>20))
			time.Sleep(20 * time.Millisecond)
		}
	}()
	return peak
}

func (w *world) expectStalledReadersAreCheap(p *person, method string, req proto.Message) {
	w.t.Helper()
	before := liveHeapMiB()
	peak := watchHeapPeak(w.t)
	w.callAndNeverRead(p, method, req, stalledReaders)
	time.Sleep(unaryDeadline / 2)
	during := liveHeapMiB()
	time.Sleep(unaryDeadline)
	after := liveHeapMiB()
	w.t.Logf("%s: live heap %d MiB before, %d MiB with %d stalled readers, %d MiB past the %s deadline, peak %d MiB", method, before, during, stalledReaders, after, unaryDeadline, peak.Load())
	if pinned := max(during, after); pinned > before+allowedHeapMiB {
		w.t.Fatalf("one device pins %d MiB with %d calls of %s it never reads", pinned-before, stalledReaders, method)
	}
}

func TestUnreadLogPagesDoNotFillTheMemory(t *testing.T) { //nolint:paralleltest // it measures the heap, so it runs alone
	w := newWorldTuned(t, tuneStalledReaders)
	alice := w.register("alice")
	group := w.newGroup(alice, "page")
	for range 13 {
		if err := w.sendLarge(alice, group, 0); err != nil {
			t.Fatal(err)
		}
	}
	w.signIn(alice)

	w.expectStalledReadersAreCheap(alice, "GetLog", &roomsv1.GetLogRequest{GroupId: group})
}

func TestUnreadWelcomesDoNotFillTheMemory(t *testing.T) { //nolint:paralleltest // it measures the heap, so it runs alone
	w := newWorldTuned(t, tuneStalledReaders)
	mallory := w.register("mallory")
	for i := range 3 {
		label := fmt.Sprintf("sender-%d", i)
		sender := w.register(label)
		w.befriend(sender, mallory)
		if err := w.commitLarge(sender, w.newGroup(sender, label), 0, repeat(mallory, welcomesOfOneSender)); err != nil {
			t.Fatal(err)
		}
	}
	w.signIn(mallory)

	w.expectStalledReadersAreCheap(mallory, "GetWelcomes", &roomsv1.GetWelcomesRequest{})
}
