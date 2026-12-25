package platform

import (
	"bytes"
	"compress/gzip"
	"encoding/binary"
	"io"
	"net/http"
	"slices"
	"strings"

	"connectrpc.com/connect/v2"
)

const (
	// The flag of a gzip message in the prefix of a gRPC one.
	envelopeCompressed = 1
	gateChunkBytes     = 4 << 10
)

var errSecondMessage = connect.NewError(connect.CodeUnimplemented, "a request has one message")

// hasCompressedBody is true for the encodings no client of ours uses. Their unpacked size cannot be told before
// connect unpacks them, unlike that of a gRPC message.
func hasCompressedBody(r *http.Request) bool {
	for _, header := range []string{"Content-Encoding", "Connect-Content-Encoding"} {
		if encoding := r.Header.Get(header); encoding != "" && encoding != "identity" {
			return true
		}
	}
	return false
}

// isGRPC reads the type as connect does, whatever its case and the spaces around it.
func isGRPC(r *http.Request) bool {
	return strings.HasPrefix(strings.ToLower(strings.TrimSpace(r.Header.Get("Content-Type"))), "application/grpc")
}

// messageGate keeps a gRPC body from connect until its first message is whole. connect unpacks a message before
// it waits for the end of the request, so the pool is charged the unpacked size before connect gets any of it.
type messageGate struct {
	held []byte
	open bool
	err  error
	end  int64
}

func (g *messageGate) read(p []byte, b *guardedBody) (int, error) {
	for !g.open {
		g.held = slices.Grow(g.held, gateChunkBytes)
		n, err := b.take(g.held[len(g.held):cap(g.held)])
		if b.refused != nil {
			return 0, b.refused
		}
		g.held, g.err = g.held[:len(g.held)+n], err
		if g.end == 0 && len(g.held) >= envelopeBytes {
			g.end = envelopeBytes + int64(binary.BigEndian.Uint32(g.held[1:envelopeBytes]))
		}
		if g.passed(b) {
			return b.refuse(errSecondMessage)
		}
		zipped, whole := g.firstMessage(b.max)
		g.open = whole || err != nil
		if zipped != nil && !b.coverUnpacked(zipped) {
			return b.refuse(noRoomForBody())
		}
	}
	switch {
	case len(g.held) > 0:
		n := copy(p, g.held)
		if g.held = g.held[n:]; len(g.held) == 0 {
			g.held = nil
		}
		return n, nil
	case g.err != nil:
		return 0, g.err
	}
	n, err := b.take(p)
	if g.passed(b) {
		return b.refuse(errSecondMessage)
	}
	return n, err
}

// passed is true once bytes came after the first message. No call of ours takes a second one, and connect would
// unpack it, at a size nobody charged, before it refuses it.
func (g *messageGate) passed(b *guardedBody) bool { return g.end > 0 && b.read > g.end }

// firstMessage reports whether connect may have the body read so far, and the gzip message in it to charge for.
func (g *messageGate) firstMessage(limit int64) (zipped []byte, whole bool) {
	switch {
	case g.end == 0:
		return nil, false
	// A message past the limit is refused by connect for its size.
	case g.held[0]&envelopeCompressed == 0 || g.end-envelopeBytes > limit:
		return nil, true
	case int64(len(g.held)) < g.end:
		return nil, false
	}
	return g.held[envelopeBytes:g.end], true
}

// unpackedSize counts what connect will unpack of a gzip message, up to limit. A broken one counts as far as it
// goes: connect refuses it.
func unpackedSize(zipped []byte, limit int64) int64 {
	reader, err := gzip.NewReader(bytes.NewReader(zipped))
	if err != nil {
		return 0
	}
	n, _ := io.Copy(io.Discard, io.LimitReader(reader, limit))
	return n
}

func (b *guardedBody) coverUnpacked(zipped []byte) bool {
	// A stream has given its bytes back once its request is in.
	if b.whole && !b.keeps {
		return true
	}
	n := unpackedSize(zipped, b.max)
	b.hold.whole = max(n, int64(len(zipped))+envelopeBytes)
	return b.hold.cover(n)
}
