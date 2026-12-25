package mls

import (
	"errors"
	"fmt"
)

type Call int

const (
	SendMessage Call = iota + 1
	SendCommit
)

const (
	ContentApplication = 1
	ContentProposal    = 2
	ContentCommit      = 3

	versionMLS10      = 1
	wireFormatPrivate = 2
)

var (
	ErrDecode      = errors.New("mls: header does not decode")
	ErrVersion     = errors.New("mls: version is not mls10")
	ErrWireFormat  = errors.New("mls: wire format is not PrivateMessage")
	ErrContentType = errors.New("mls: content type is not valid")
	ErrCall        = errors.New("mls: content type does not match the call")
)

type Header struct {
	GroupID     []byte
	Epoch       uint64
	ContentType uint8
}

func ParseHeader(msg []byte, call Call) (Header, error) {
	if len(msg) < 4 {
		return Header{}, ErrDecode
	}
	if msg[0] != 0 || msg[1] != versionMLS10 {
		return Header{}, ErrVersion
	}
	if msg[2] != 0 || msg[3] != wireFormatPrivate {
		return Header{}, ErrWireFormat
	}
	rest := msg[4:]
	n, rest, ok := readVarint(rest)
	if !ok || uint64(len(rest)) < n {
		return Header{}, ErrDecode
	}
	h := Header{GroupID: rest[:n]}
	rest = rest[n:]
	if len(rest) < 9 {
		return Header{}, ErrDecode
	}
	for _, b := range rest[:8] {
		h.Epoch = h.Epoch<<8 | uint64(b)
	}
	h.ContentType = rest[8]
	switch h.ContentType {
	case ContentApplication, ContentProposal:
		if call != SendMessage {
			return Header{}, ErrCall
		}
	case ContentCommit:
		if call != SendCommit {
			return Header{}, ErrCall
		}
	default:
		return Header{}, fmt.Errorf("%w: %d", ErrContentType, h.ContentType)
	}
	return h, nil
}

var minForSize = map[int]uint64{2: 1 << 6, 4: 1 << 14}

func readVarint(b []byte) (uint64, []byte, bool) {
	if len(b) == 0 {
		return 0, nil, false
	}
	size := 1 << (b[0] >> 6)
	if size == 8 || len(b) < size {
		return 0, nil, false
	}
	v := uint64(b[0] & 0x3f)
	for _, c := range b[1:size] {
		v = v<<8 | uint64(c)
	}
	if size > 1 && v < minForSize[size] {
		return 0, nil, false
	}
	return v, b[size:], true
}
