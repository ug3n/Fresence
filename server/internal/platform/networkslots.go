package platform

import "sync"

// NetworkSlots caps concurrent work per network: limit for each narrow key, WiderNetworkFactor times
// that for each wider key (see ClientAddress.Networks). Keys are dropped when their count reaches
// zero, so the maps hold at most the work in flight.
type NetworkSlots struct {
	mu     sync.Mutex
	limit  int
	narrow map[string]int
	wide   map[string]int
}

func NewNetworkSlots(limit int) *NetworkSlots {
	return &NetworkSlots{limit: limit, narrow: map[string]int{}, wide: map[string]int{}}
}

// Acquire takes a slot on every network key and returns its release, or false when one key is full.
func (s *NetworkSlots) Acquire(networks []string) (release func(), ok bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i, network := range networks {
		counts, limit := s.counts(i)
		if counts[network] >= limit {
			return nil, false
		}
	}
	for i, network := range networks {
		counts, _ := s.counts(i)
		counts[network]++
	}
	var once sync.Once
	return func() { once.Do(func() { s.release(networks) }) }, true
}

func (s *NetworkSlots) counts(i int) (map[string]int, int) {
	if i == 0 {
		return s.narrow, s.limit
	}
	return s.wide, s.limit * WiderNetworkFactor
}

func (s *NetworkSlots) release(networks []string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i, network := range networks {
		counts, _ := s.counts(i)
		if counts[network]--; counts[network] <= 0 {
			delete(counts, network)
		}
	}
}
