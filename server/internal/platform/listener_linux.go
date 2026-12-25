package platform

import (
	"errors"
	"fmt"
	"syscall"

	"golang.org/x/sys/unix"
)

const unsentLimit = 128 << 10

// limitUnsent is a ListenConfig.Control that accepted connections inherit. A blocked write returns only once a
// third of the send buffer has left, and the kernel grows that buffer to 4 MB: a slow reader looks stalled.
// Unlike SO_SNDBUF, this limit leaves the bytes in flight, and so a fast download, alone.
func limitUnsent(_, _ string, conn syscall.RawConn) error {
	var optErr error
	err := conn.Control(func(fd uintptr) {
		optErr = unix.SetsockoptInt(int(fd), unix.IPPROTO_TCP, unix.TCP_NOTSENT_LOWAT, unsentLimit)
	})
	if err := errors.Join(err, optErr); err != nil {
		return fmt.Errorf("limit unsent bytes: %w", err)
	}
	return nil
}
