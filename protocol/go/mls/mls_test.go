package mls_test

import (
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"strconv"
	"testing"

	"github.com/ug3n/Fresence/protocol/go/mls"
)

type vectors struct {
	Accepted []struct {
		Call        string `json:"call"`
		ContentType uint8  `json:"content_type"`
		Epoch       string `json:"epoch"`
		GroupID     string `json:"group_id"`
		Message     string `json:"message"`
		Name        string `json:"name"`
	} `json:"accepted"`
	Refused []struct {
		Call    string `json:"call"`
		Message string `json:"message"`
		Name    string `json:"name"`
		Reason  string `json:"reason"`
	} `json:"refused"`
}

func call(tb testing.TB, name string) mls.Call {
	tb.Helper()
	switch name {
	case "SendMessage":
		return mls.SendMessage
	case "SendCommit":
		return mls.SendCommit
	}
	tb.Fatalf("unknown call %q", name)
	return 0
}

func load(tb testing.TB) vectors {
	tb.Helper()
	raw, err := os.ReadFile("../../tests/testdata/vectors/mls/framing.json")
	if err != nil {
		tb.Fatal(err)
	}
	var v vectors
	if err := json.Unmarshal(raw, &v); err != nil {
		tb.Fatal(err)
	}
	return v
}

func TestAccepted(t *testing.T) {
	t.Parallel()
	for _, c := range load(t).Accepted {
		t.Run(c.Name, func(t *testing.T) {
			t.Parallel()
			msg, _ := hex.DecodeString(c.Message)
			h, err := mls.ParseHeader(msg, call(t, c.Call))
			if err != nil {
				t.Fatal(err)
			}
			epoch, _ := strconv.ParseUint(c.Epoch, 10, 64)
			if h.Epoch != epoch || h.ContentType != c.ContentType || hex.EncodeToString(h.GroupID) != c.GroupID {
				t.Fatalf("got %+v", h)
			}
		})
	}
}

func TestRefused(t *testing.T) {
	t.Parallel()
	want := map[string]error{
		"wire_format":  mls.ErrWireFormat,
		"version":      mls.ErrVersion,
		"content_type": mls.ErrContentType,
		"call":         mls.ErrCall,
		"decode":       mls.ErrDecode,
	}
	for _, c := range load(t).Refused {
		t.Run(c.Name+"/"+c.Call, func(t *testing.T) {
			t.Parallel()
			msg, _ := hex.DecodeString(c.Message)
			_, err := mls.ParseHeader(msg, call(t, c.Call))
			if !errors.Is(err, want[c.Reason]) {
				t.Fatalf("got %v, want %s", err, c.Reason)
			}
		})
	}
}
