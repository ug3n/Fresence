package platform

import (
	"sync"
	"time"

	"golang.org/x/time/rate"
)

// WiderNetworkFactor is how many times more than a narrow network its wider site gets.
const WiderNetworkFactor = 4

// NetworkLimiter takes a token from every network key of a caller, narrowest first (see
// ClientAddress.Networks); each wider key has WiderNetworkFactor times the rate and burst.
type NetworkLimiter struct {
	mu     sync.Mutex
	narrow *KeyedLimiter
	wide   *KeyedLimiter
}

func NewNetworkLimiter(clock Clock, limit rate.Limit, burst int) *NetworkLimiter {
	return &NetworkLimiter{
		narrow: NewKeyedLimiter(clock, limit, burst),
		wide:   NewKeyedLimiter(clock, limit*WiderNetworkFactor, burst*WiderNetworkFactor),
	}
}

// Take returns 0 when every key had a token, or how long to wait for the key that is empty.
func (l *NetworkLimiter) Take(networks []string) time.Duration {
	return l.TakeN(networks, 1)
}

// Wait is how long TakeN would make the caller wait; it spends nothing and adds no key.
func (l *NetworkLimiter) Wait(networks []string, n int) time.Duration {
	for i, network := range networks {
		if w := l.of(i).Wait(network, n); w > 0 {
			return w
		}
	}
	return 0
}

// TakeN is Take for n tokens of every key. A call an empty wider key refuses adds no narrower one.
func (l *NetworkLimiter) TakeN(networks []string, n int) time.Duration {
	// Held from the look at the wider keys to their charge, so no other call empties one in between.
	l.mu.Lock()
	defer l.mu.Unlock()
	for i := 1; i < len(networks); i++ {
		if w := l.wide.Wait(networks[i], n); w > 0 {
			return w
		}
	}
	for i, network := range networks {
		if w := l.of(i).TakeN(network, n); w > 0 {
			return w
		}
	}
	return 0
}

func (l *NetworkLimiter) of(i int) *KeyedLimiter {
	if i == 0 {
		return l.narrow
	}
	return l.wide
}
