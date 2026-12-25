package platform

import (
	"cmp"
	"errors"
	"fmt"
	"io"
	"net/http"
	"time"
)

// DefaultWriteStall outlasts a proxy in front: it takes nothing from here until a third of its own send buffer,
// up to 4 MB, has left for the client, which is 140 s at 10 KB/s.
const DefaultWriteStall = 3 * time.Minute

// defaultDownloadPace has a window over DefaultWriteStall, so one such pause of the proxy never spends it all.
var defaultDownloadPace = Pace{Rate: 8 << 10, Window: 4 * time.Minute}

const downloadChunk = 32 << 10

// DownloadSlots caps the downloads of one route that run at once, per network and in all, and ends one whose
// client takes no bytes or falls behind the pace.
type DownloadSlots struct {
	address  ClientAddress
	networks *NetworkSlots
	total    chan struct{}
	stall    time.Duration
	pace     Pace
}

// NewDownloadSlots takes a zero stall as DefaultWriteStall and a zero pace as 8 KiB/s over 4 minutes.
func NewDownloadSlots(address ClientAddress, perNetwork, inAll int, stall time.Duration, pace Pace) *DownloadSlots {
	if stall <= 0 {
		stall = DefaultWriteStall
	}
	pace = cmp.Or(pace, defaultDownloadPace)
	return &DownloadSlots{address: address, networks: NewNetworkSlots(perNetwork), total: make(chan struct{}, inAll), stall: stall, pace: pace}
}

func (d *DownloadSlots) Networks(r *http.Request) []string {
	return d.address.RequestNetworks(r)
}

func (d *DownloadSlots) Stall() time.Duration {
	return d.stall
}

// Acquire takes a slot of the networks and one of all, or neither.
func (d *DownloadSlots) Acquire(networks []string) (release func(), ok bool) {
	releaseNetwork, ok := d.networks.Acquire(networks)
	if !ok {
		return nil, false
	}
	select {
	case d.total <- struct{}{}:
	default:
		releaseNetwork()
		return nil, false
	}
	return func() {
		<-d.total
		releaseNetwork()
	}, true
}

// DownloadSourceError marks a failure of the body being sent, which a client that went away does not cause.
type DownloadSourceError struct{ error }

// Copy pushes body to w. A write may block for the stall, and all writes together may fall behind the pace by its
// window: a client that reads nothing or a byte now and then would otherwise hold this goroutine and the
// connection behind body for good.
func (d *DownloadSlots) Copy(w http.ResponseWriter, body io.Reader) error {
	rc := http.NewResponseController(w)
	client := newAllowance(d.pace)
	buf := make([]byte, downloadChunk)
	for {
		n, readErr := body.Read(buf)
		if n > 0 {
			start := time.Now()
			_ = rc.SetWriteDeadline(start.Add(client.patience(d.stall)))
			if _, err := w.Write(buf[:n]); err != nil {
				return fmt.Errorf("write to client: %w", err)
			}
			client.spend(time.Since(start), n)
			// An HTTP/2 deadline ends the stream when it fires, writing or not: it must not run during body.Read.
			_ = rc.SetWriteDeadline(time.Time{})
		}
		if errors.Is(readErr, io.EOF) {
			return nil
		}
		if readErr != nil {
			return DownloadSourceError{readErr}
		}
	}
}
