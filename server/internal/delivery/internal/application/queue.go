package application

import "sync"

// queue is a stream's FIFO of up to streamBuffer items. Unlike a buffered channel it holds memory only for
// the items waiting, and an idle stream drops its backing array.
type queue struct {
	mu    sync.Mutex
	items []item
	head  int
	ready chan struct{}
}

const queueKeep = 16

func newQueue() *queue { return &queue{ready: make(chan struct{}, 1)} }

func (q *queue) put(it item) bool {
	q.mu.Lock()
	if len(q.items)-q.head >= streamBuffer {
		q.mu.Unlock()
		return false
	}
	if q.head > 0 && len(q.items) == cap(q.items) {
		n := copy(q.items, q.items[q.head:])
		clear(q.items[n:])
		q.items, q.head = q.items[:n], 0
	}
	q.items = append(q.items, it)
	q.mu.Unlock()
	select {
	case q.ready <- struct{}{}:
	default:
	}
	return true
}

func (q *queue) pop() (item, bool) {
	q.mu.Lock()
	defer q.mu.Unlock()
	if q.head == len(q.items) {
		return item{}, false
	}
	it := q.items[q.head]
	q.items[q.head] = item{}
	q.head++
	if q.head == len(q.items) {
		q.head = 0
		if cap(q.items) > queueKeep {
			q.items = nil
		} else {
			q.items = q.items[:0]
		}
	}
	return it, true
}
