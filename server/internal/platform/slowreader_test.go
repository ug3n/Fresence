package platform_test

import (
	"bytes"
	"context"
	"io"
	"log/slog"
	"net"
	"net/http"
	"strconv"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/platform"
)

// pacedConn takes at most perSecond bytes a second off the socket, as a slow link does.
type pacedConn struct {
	net.Conn
	perSecond int
	start     time.Time
	taken     int
}

func (c *pacedConn) Read(p []byte) (int, error) {
	n, err := c.Conn.Read(p[:min(len(p), 4<<10)])
	c.taken += n
	time.Sleep(time.Until(c.start.Add(time.Duration(c.taken) * time.Second / time.Duration(c.perSecond))))
	return n, err
}

func TestASlowReaderThatKeepsReadingGetsTheWholeDownload(t *testing.T) {
	t.Parallel()
	// The kernel wakes a blocked writer when a third of its send buffer (up to 4 MiB) is free, which this pace drains well within the stall.
	const size, perSecond = 24 << 20, 8 << 20
	slots := platform.NewDownloadSlots(platform.ClientAddress{}, 1, 1, 700*time.Millisecond, platform.Pace{})
	handler := http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Length", strconv.Itoa(size))
		if err := slots.Copy(w, bytes.NewReader(make([]byte, size))); err != nil {
			t.Log(err)
		}
	})
	server := platform.NewHTTPServer(
		platform.Config{Addr: "127.0.0.1:0", ShutdownTimeout: time.Second}, slog.New(slog.DiscardHandler), handler, nil)
	if err := server.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = server.Stop(context.Background()) })
	client := &http.Client{Transport: &http.Transport{DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
		conn, err := new(net.Dialer).DialContext(ctx, network, addr)
		if err != nil {
			return nil, err
		}
		// A slow link holds little: the buffer a fast loopback grows would take the whole download at once.
		tcp, ok := conn.(*net.TCPConn)
		if !ok {
			return conn, nil
		}
		if err := tcp.SetReadBuffer(128 << 10); err != nil {
			return nil, err
		}
		return &pacedConn{Conn: conn, perSecond: perSecond, start: time.Now()}, nil
	}}}
	t.Cleanup(client.CloseIdleConnections)
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, "http://"+server.Addr().String(), nil)
	if err != nil {
		t.Fatal(err)
	}

	res, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	got, err := io.Copy(io.Discard, res.Body)

	if got != size || err != nil {
		t.Fatalf("got %d of %d bytes: %v", got, size, err)
	}
}
