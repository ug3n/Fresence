package platform

import "sync"

const (
	// A body is charged at least this much from its first read, for what a request costs besides its bytes.
	leastBodyBytes = 32 << 10

	sessionBodyPool  = 80 << 20
	sessionBodyShare = 640 << 10
	// An account may hold the largest call, past its share, while at most this much of the pool is used.
	largeBodyRoom = 8 << 20

	publicBodyPool  = 32 << 20
	publicBodyShare = 256 << 10

	answerPool  = 64 << 20
	answerShare = 8 << 20
	// An account holds more than one answer only while at most this much of the pool is used.
	sharedAnswerRoom = 16 << 20
)

// bytePool counts the bytes held by request bodies or by large answers, in all and by the keys of their owners:
// an account, or a network and its wider site.
type bytePool struct {
	size, share         int64
	largest, largeUntil int64

	mu   sync.Mutex
	used int64
	held map[string]int64
}

func newSessionBodyPool() *bytePool {
	return &bytePool{
		size: sessionBodyPool, share: sessionBodyShare,
		largest: sessionReadMaxBytes + envelopeBytes, largeUntil: largeBodyRoom,
		held: map[string]int64{},
	}
}

func newPublicBodyPool() *bytePool {
	return &bytePool{size: publicBodyPool, share: publicBodyShare, held: map[string]int64{}}
}

func newAnswerPool() *bytePool {
	return &bytePool{size: answerPool, share: answerShare, largeUntil: sharedAnswerRoom, held: map[string]int64{}}
}

// spare is what the owner may still take when one key of it holds at most limit.
func (p *bytePool) spare(owner []string, limit int64) int64 {
	spare := p.size
	for i, key := range owner {
		if i > 0 {
			limit *= WiderNetworkFactor
		}
		spare = min(spare, FairShare(limit, p.size, p.used)-p.held[key])
	}
	return spare
}

// byteHold is what one body or answer holds of a pool.
type byteHold struct {
	pool  *bytePool
	owner []string
	// The most it can come to.
	whole int64
	bytes int64
}

// cover charges the body for n bytes, or reports that the pool has no room for its owner.
func (h *byteHold) cover(n int64) bool {
	n = max(n, leastBodyBytes)
	if n <= h.bytes {
		return true
	}
	p := h.pool
	p.mu.Lock()
	defer p.mu.Unlock()
	grow := n - h.bytes
	if grow > p.spare(h.owner, p.share) {
		room := p.spare(h.owner, p.largest)
		if p.used > p.largeUntil || grow > room {
			return false
		}
		// Past the share the whole body is taken at once, so a call let through is never cut off halfway.
		grow = max(grow, min(h.whole-h.bytes, room))
	}
	h.add(grow)
	return true
}

// coverWhole charges an answer, which is in memory already, in full. An owner that holds none gets one while the
// pool has room; more of them only up to its share and while at most largeUntil is used.
func (h *byteHold) coverWhole() bool {
	p := h.pool
	p.mu.Lock()
	defer p.mu.Unlock()
	held := p.held[h.owner[0]]
	if h.whole > p.size-p.used || held > 0 && (p.used > p.largeUntil || held+h.whole > p.share) {
		return false
	}
	h.add(h.whole)
	return true
}

// add is called with the pool locked.
func (h *byteHold) add(n int64) {
	h.pool.used += n
	for _, key := range h.owner {
		h.pool.held[key] += n
	}
	h.bytes += n
}

func (h *byteHold) leave() {
	if h.bytes == 0 {
		return
	}
	p := h.pool
	p.mu.Lock()
	defer p.mu.Unlock()
	p.used -= h.bytes
	for _, key := range h.owner {
		if p.held[key] -= h.bytes; p.held[key] == 0 {
			delete(p.held, key)
		}
	}
	h.bytes = 0
}
