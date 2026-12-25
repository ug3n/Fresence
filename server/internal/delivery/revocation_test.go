package delivery_test

import (
	"bytes"
	"encoding/binary"
	"io"
	"net/http"
	"sync"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"

	deliveryv1 "github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1"
	"github.com/ug3n/Fresence/protocol/go/gen/fresence/delivery/v1/deliveryv1connect"
)

type heldSubscribe struct {
	body *io.PipeWriter

	mu    sync.Mutex
	msgs  []*deliveryv1.SubscribeResponse
	trail []byte
	err   error
	done  chan struct{}
}

func (w *world) holdSubscribe(p *person) *heldSubscribe {
	w.t.Helper()
	reader, writer := io.Pipe()
	req, err := http.NewRequestWithContext(w.t.Context(), http.MethodPost, w.app.URL+deliveryv1connect.DeliveryServiceSubscribeProcedure, reader)
	if err != nil {
		w.t.Fatal(err)
	}
	req.Header.Set("Content-Type", "application/connect+proto")
	req.Header.Set("Connect-Protocol-Version", "1")
	req.Header.Set("Authorization", "Bearer "+p.token)
	h := &heldSubscribe{body: writer, done: make(chan struct{})}
	go h.read(req)
	return h
}

func (h *heldSubscribe) read(req *http.Request) {
	defer close(h.done)
	fail := func(err error) {
		h.mu.Lock()
		h.err = err
		h.mu.Unlock()
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		fail(err)
		return
	}
	defer func() { _ = resp.Body.Close() }()
	for {
		var prefix [5]byte
		if _, err := io.ReadFull(resp.Body, prefix[:]); err != nil {
			fail(err)
			return
		}
		data := make([]byte, binary.BigEndian.Uint32(prefix[1:]))
		if _, err := io.ReadFull(resp.Body, data); err != nil {
			fail(err)
			return
		}
		h.mu.Lock()
		if prefix[0] != 0 {
			h.trail = data
			h.mu.Unlock()
			return
		}
		m := &deliveryv1.SubscribeResponse{}
		if proto.Unmarshal(data, m) == nil {
			h.msgs = append(h.msgs, m)
		}
		h.mu.Unlock()
	}
}

func (h *heldSubscribe) complete(t *testing.T) {
	t.Helper()
	if _, err := h.body.Write(make([]byte, 5)); err != nil {
		t.Fatal(err)
	}
	if err := h.body.Close(); err != nil {
		t.Fatal(err)
	}
}

func (h *heldSubscribe) heard(group []byte, seq uint64) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	for _, m := range h.msgs {
		if item := m.GetGroupLog(); item != nil && bytes.Equal(item.GetGroupId(), group) && item.GetSeq() == seq {
			return true
		}
	}
	return false
}

func TestASubscribeHeldBackOverARevocationDoesNotOpen(t *testing.T) {
	t.Parallel()
	w := newWorld(t)
	alice, bob := w.register("alice"), w.register("bob")
	tablet := w.sibling(bob)
	group := w.newGroup(alice, "held")
	w.add(group, alice, bob)
	witness := w.subscribe(tablet)
	witness.waitOpen()
	held := w.holdSubscribe(tablet)
	time.Sleep(time.Second)

	w.revokeDevice(bob, tablet.actor)
	_ = witness.ended()
	held.complete(t)
	time.Sleep(time.Second)
	seq := w.send(group, alice)

	select {
	case <-held.done:
		t.Logf("the held stream ended: trailer %s, error %v", held.trail, held.err)
	case <-time.After(5 * time.Second):
		t.Errorf("the stream of a revoked device is open 6 s after it was revoked; it heard the new entry: %v", held.heard(group, seq))
	}
	if held.heard(group, seq) {
		t.Errorf("a revoked device was told of entry %d", seq)
	}
}
