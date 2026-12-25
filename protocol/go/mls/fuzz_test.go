package mls_test

import (
	"bytes"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"testing"

	"github.com/ug3n/Fresence/protocol/go/mls"
)

var privateMessagePrefix = []byte{0, 1, 0, 2}

var sentinels = []error{mls.ErrDecode, mls.ErrVersion, mls.ErrWireFormat, mls.ErrContentType, mls.ErrCall}

func callByte(c mls.Call) byte {
	if c == mls.SendCommit {
		return 1
	}
	return 0
}

func addSeed(f *testing.F, message, callName string) {
	f.Helper()
	msg, err := hex.DecodeString(message)
	if err != nil {
		f.Fatal(err)
	}
	f.Add(msg, callByte(call(f, callName)))
}

func isPackageError(err error) bool {
	for _, s := range sentinels {
		if errors.Is(err, s) {
			return true
		}
	}
	return false
}

func checkAccepted(t *testing.T, msg []byte, c mls.Call, h mls.Header) {
	t.Helper()
	if !bytes.HasPrefix(msg, privateMessagePrefix) {
		t.Fatalf("accepted %x: not a mls10 PrivateMessage", msg)
	}
	switch c {
	case mls.SendMessage:
		if h.ContentType != mls.ContentApplication && h.ContentType != mls.ContentProposal {
			t.Fatalf("SendMessage accepted content type %d", h.ContentType)
		}
	case mls.SendCommit:
		if h.ContentType != mls.ContentCommit {
			t.Fatalf("SendCommit accepted content type %d", h.ContentType)
		}
	}
	tail := binary.BigEndian.AppendUint64(append([]byte(nil), h.GroupID...), h.Epoch)
	tail = append(tail, h.ContentType)
	if !bytes.Contains(msg[len(privateMessagePrefix):], tail) {
		t.Fatalf("header %+v does not re-encode into the bytes of %x", h, msg)
	}
}

func FuzzParseHeader(f *testing.F) {
	v := load(f)
	for _, c := range v.Accepted {
		addSeed(f, c.Message, c.Call)
	}
	for _, c := range v.Refused {
		addSeed(f, c.Message, c.Call)
	}

	f.Fuzz(func(t *testing.T, msg []byte, callSel byte) {
		c := mls.SendMessage
		if callSel&1 == 1 {
			c = mls.SendCommit
		}
		h, err := mls.ParseHeader(msg, c)
		if err != nil {
			if !isPackageError(err) {
				t.Fatalf("error %v is not one of the package errors", err)
			}
			return
		}
		checkAccepted(t, msg, c, h)
	})
}
