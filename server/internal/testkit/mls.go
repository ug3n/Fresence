package testkit

import "encoding/binary"

const (
	ContentApplication = 1
	ContentProposal    = 2
	ContentCommit      = 3
)

// MLSMessage is a PrivateMessage with a valid framing header and an opaque body: all the delivery service reads.
func MLSMessage(group []byte, epoch uint64, content uint8) []byte {
	msg := []byte{0, 1, 0, 2, byte(len(group))} //nolint:gosec // a group id is 32 bytes
	msg = append(msg, group...)
	msg = binary.BigEndian.AppendUint64(msg, epoch)
	return append(msg, content, 0, 4, 1, 2, 3, 4)
}
