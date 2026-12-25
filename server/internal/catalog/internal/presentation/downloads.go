package presentation

import (
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

const (
	// slotsPerNetwork is generous for one household or office behind a NAT and small for a crawler.
	slotsPerNetwork = 4
	// slotsInAll is the ceiling of upstream connections; clients refused here fall back to GitHub.
	slotsInAll = 64
)

type Settings struct {
	// WriteStall ends a download whose client takes no bytes for this long; zero is platform.DefaultWriteStall.
	WriteStall time.Duration
	// Pace is the least a download may be taken at; zero is the default of platform.DownloadSlots.
	Pace platform.Pace
}

func NewDownloads(address platform.ClientAddress, s Settings) *platform.DownloadSlots {
	return platform.NewDownloadSlots(address, slotsPerNetwork, slotsInAll, s.WriteStall, s.Pace)
}
