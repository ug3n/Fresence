package platform

import (
	"log/slog"
	"time"

	"github.com/nats-io/nats.go/jetstream"
)

func SetAfterPublish(r *Relay, f func(ids []int64)) { r.afterPublish = f }

func SetInboxCleanup(r *Relay, every time.Duration) { r.inboxEvery = every }

func SetRelayLog(r *Relay, log *slog.Logger) { r.log = log }

// KillRelay cancels the relay loop where it stands, as a crash would.
func KillRelay(r *Relay) { r.cancel() }

func SetAck(s *Subscribers, wait time.Duration, ack func(jetstream.Msg) error) {
	s.ackWait, s.ack = wait, ack
}

func SetRetry(s *Subscribers, first, longest, retention time.Duration) {
	s.firstRetry, s.maxRetry, s.retention = first, longest, retention
}

type (
	BodyPool = bytePool
	BodyHold = byteHold
)

func NewSessionBodyPool() *BodyPool { return newSessionBodyPool() }

func NewPublicBodyPool() *BodyPool { return newPublicBodyPool() }

func NewAnswerPool() *BodyPool { return newAnswerPool() }

// Answer charges an answer of n bytes to the account, as HoldLargeAnswer does.
func (p *bytePool) Answer(n int64, account string) (*BodyHold, bool) {
	h := p.Open(n, account)
	return h, h.coverWhole()
}

// Open starts a body that can come to at most whole bytes.
func (p *bytePool) Open(whole int64, owner ...string) *BodyHold {
	return &byteHold{pool: p, owner: owner, whole: whole}
}

func (p *bytePool) Holders() (used int64, keys int) { return p.used, len(p.held) }

func (h *byteHold) Cover(n int64) bool { return h.cover(n) }

func (h *byteHold) Leave() { h.leave() }

// Write is one write of a download: how long it blocked and the bytes it moved.
type Write struct {
	Waited time.Duration
	Bytes  int
}

// CutsDownload tells whether a write of these outlasts the deadline d gives it.
func CutsDownload(d *DownloadSlots, writes []Write) bool {
	client := newAllowance(d.pace)
	for _, w := range writes {
		if w.Waited >= client.patience(d.stall) {
			return true
		}
		client.spend(w.Waited, w.Bytes)
	}
	return false
}

// CloseListener takes the listener away from under a serving server, as a fault of the socket would.
func CloseListener(s *HTTPServer) error { return s.listener.Close() }
