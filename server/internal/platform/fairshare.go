package platform

const fairShareDivisor = 16

// FairShare is what one holder may hold of a resource of the given capacity with used taken: limit, but never
// more than a sixteenth of what is free. It is the dynamic threshold of shared switch buffers (Choudhury and
// Hahne), so the resource cannot be filled and a newcomer always finds room.
func FairShare(limit, capacity, used int64) int64 {
	return max(0, min(limit, (capacity-used)/fairShareDivisor))
}
