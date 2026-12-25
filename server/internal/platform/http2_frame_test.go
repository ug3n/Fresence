package platform

import (
	"bytes"
	"io"
	"net"
	"net/http"
	"testing"
	"time"

	"golang.org/x/net/http2"
	"golang.org/x/net/http2/hpack"
)

func postHeaders(t *testing.T) []byte {
	t.Helper()
	var block bytes.Buffer
	encoder := hpack.NewEncoder(&block)
	for _, field := range [][2]string{{":method", "POST"}, {":scheme", "http"}, {":authority", "stand"}, {":path", "/"}} {
		if err := encoder.WriteField(hpack.HeaderField{Name: field[0], Value: field[1]}); err != nil {
			t.Fatal(err)
		}
	}
	return block.Bytes()
}

func allowedFrame(t *testing.T, framer *http2.Framer) uint32 {
	t.Helper()
	for {
		frame, err := framer.ReadFrame()
		if err != nil {
			t.Fatal(err)
		}
		settings, ok := frame.(*http2.SettingsFrame)
		if !ok || settings.IsAck() {
			continue
		}
		if size, ok := settings.Value(http2.SettingMaxFrameSize); ok {
			return size
		}
		return 16 << 10
	}
}

// OkHttp puts as much of a body into one frame as the server allows.
func TestASlowHTTP2BodyInTheLargestFramesReachesTheHandlerAsItArrives(t *testing.T) {
	t.Parallel()
	const arrived = 64 << 10
	reached := make(chan int, 1)
	s := startServer(t, time.Second, http.HandlerFunc(func(_ http.ResponseWriter, r *http.Request) {
		n, _ := io.ReadFull(r.Body, make([]byte, arrived/2))
		reached <- n
	}))
	conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", s.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = conn.Close() })
	if _, err := io.WriteString(conn, http2.ClientPreface); err != nil {
		t.Fatal(err)
	}
	framer := http2.NewFramer(conn, conn)
	if err := framer.WriteSettings(); err != nil {
		t.Fatal(err)
	}
	allowed := allowedFrame(t, framer)
	if err := framer.WriteHeaders(http2.HeadersFrameParam{StreamID: 1, BlockFragment: postHeaders(t), EndHeaders: true}); err != nil {
		t.Fatal(err)
	}
	var body bytes.Buffer
	frames := http2.NewFramer(&body, nil)
	for body.Len() < arrived {
		if err := frames.WriteData(1, false, make([]byte, allowed)); err != nil {
			t.Fatal(err)
		}
	}

	if _, err := conn.Write(body.Bytes()[:arrived]); err != nil {
		t.Fatal(err)
	}

	select {
	case n := <-reached:
		if n != arrived/2 {
			t.Fatalf("the handler got %d bytes, want %d", n, arrived/2)
		}
	case <-time.After(5 * time.Second):
		t.Fatalf("%d bytes of a body in frames of %d arrived, the handler got nothing", arrived, allowed)
	}
}
