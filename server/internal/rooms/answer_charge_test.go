package rooms_test

import (
	"bytes"
	"io"
	"net/http"
	"runtime"
	"strconv"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"

	roomsv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/rooms/v1"
)

const (
	// A page of 12 large messages is 3.75 MiB; 17 of them leave 256 KiB of the pool of large answers.
	poolFillers  = 17
	refusedCalls = 16
)

func (w *world) registerMany(prefix string, n int) []*person {
	w.t.Helper()
	out := make([]*person, n)
	for i := range out {
		out[i] = w.register(prefix + strconv.Itoa(i))
	}
	return out
}

// fillAnswerPool leaves one unread log page of each account, so the server holds it.
func (w *world) fillAnswerPool(group []byte, accounts []*person) {
	w.t.Helper()
	for _, p := range accounts {
		conn := w.callAndNeverRead(p, "GetLog", &roomsv1.GetLogRequest{GroupId: group}, 1)[0]
		if err := conn.SetReadDeadline(time.Now().Add(10 * time.Second)); err != nil {
			w.t.Fatal(err)
		}
		status := make([]byte, len("HTTP/1.1 200"))
		if _, err := io.ReadFull(conn, status); err != nil {
			w.t.Fatal(err)
		}
		if string(status) != "HTTP/1.1 200" {
			w.t.Fatalf("a page that fills the pool got %q", status)
		}
	}
}

func (w *world) post(p *person, method string, req proto.Message) int {
	w.t.Helper()
	body, err := proto.Marshal(req)
	if err != nil {
		w.t.Fatal(err)
	}
	post, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost, w.app.ListenURL+"/fresence.rooms.v1.RoomService/"+method, bytes.NewReader(body))
	if err != nil {
		w.t.Fatal(err)
	}
	post.Header.Set("Authorization", "Bearer "+p.token)
	post.Header.Set("Content-Type", "application/proto")
	post.Header.Set("Connect-Protocol-Version", "1")
	res, err := http.DefaultClient.Do(post)
	if err != nil {
		w.t.Fatal(err)
	}
	defer func() { _ = res.Body.Close() }()
	if _, err := io.Copy(io.Discard, res.Body); err != nil {
		w.t.Fatal(err)
	}
	return res.StatusCode
}

// refusedAllocate asks once per caller and returns what the process allocated for the refusals.
func (w *world) refusedAllocate(callers []*person, method string, req proto.Message) uint64 {
	w.t.Helper()
	var before, after runtime.MemStats
	runtime.ReadMemStats(&before)
	for _, p := range callers {
		if status := w.post(p, method, req); status != http.StatusTooManyRequests {
			w.t.Fatalf("%s with the pool full got status %d, want %d", method, status, http.StatusTooManyRequests)
		}
	}
	runtime.ReadMemStats(&after)
	return after.TotalAlloc - before.TotalAlloc
}

func TestARefusedLargeAnswerIsNeverLoaded(t *testing.T) { //nolint:paralleltest // it measures allocations, so it runs alone
	w := newWorld(t)
	alice := w.register("alice")
	group := w.newGroup(alice, "crowded")
	fillers, askers := w.registerMany("filler", poolFillers), w.registerMany("asker", refusedCalls)
	w.mustCommitUnjoined(alice, group, 0, append(append([]*person{}, fillers...), askers...), nil)
	for range 13 {
		if err := w.sendLarge(alice, group, 1); err != nil {
			t.Fatal(err)
		}
	}
	mallory := w.register("mallory")
	for i := range 3 {
		sender := w.registerMany("sender-"+strconv.Itoa(i)+"-", 1)[0]
		w.befriend(sender, mallory)
		if err := w.commitLarge(sender, w.newGroup(sender, "welcomes-"+strconv.Itoa(i)), 0, repeat(mallory, welcomesOfOneSender)); err != nil {
			t.Fatal(err)
		}
	}
	w.fillAnswerPool(group, fillers)

	// A call that loads its answer allocates more than the answer; a refusal costs a few queries.
	const allowed = refusedCalls << 20
	if got := w.refusedAllocate(askers, "GetLog", &roomsv1.GetLogRequest{GroupId: group}); got > allowed {
		t.Errorf("%d refused GetLog calls allocated %d MiB, want at most %d", refusedCalls, got>>20, allowed>>20)
	}
	if got := w.refusedAllocate(repeat(mallory, refusedCalls), "GetWelcomes", &roomsv1.GetWelcomesRequest{}); got > allowed {
		t.Errorf("%d refused GetWelcomes calls allocated %d MiB, want at most %d", refusedCalls, got>>20, allowed>>20)
	}
}
