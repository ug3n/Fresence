package media_test

import (
	"bytes"
	"context"
	"io"
	"net"
	"net/http"
	"testing"
	"time"

	"github.com/ug3n/Fresence/server/internal/media"
	"github.com/ug3n/Fresence/server/internal/platform"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

func drip(conn net.Conn) {
	buf := make([]byte, 1<<10)
	for {
		time.Sleep(100 * time.Millisecond)
		if _, err := conn.Read(buf); err != nil {
			return
		}
	}
}

// bursts reads as a proxy takes from the server: nothing while its own buffer drains, then a buffer at once.
type bursts struct {
	body  io.Reader
	burst int
	pause time.Duration
	taken int
}

func (b *bursts) Read(p []byte) (int, error) {
	if b.taken >= b.burst {
		time.Sleep(b.pause)
		b.taken = 0
	}
	n, err := b.body.Read(p)
	b.taken += n
	return n, err //nolint:wrapcheck // io.EOF has to stay itself
}

// narrowClient holds little unread: the buffer a fast loopback grows would swallow a whole pause.
func narrowClient(t *testing.T) *http.Client {
	t.Helper()
	client := &http.Client{Transport: &http.Transport{DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
		conn, err := new(net.Dialer).DialContext(ctx, network, addr)
		if tcp, ok := conn.(*net.TCPConn); ok {
			err = tcp.SetReadBuffer(128 << 10)
		}
		return conn, err
	}}}
	t.Cleanup(client.CloseIdleConnections)
	return client
}

func TestADrippingDownloadLosesItsSlotToSomebodyElse(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{DownloadPace: platform.Pace{Rate: mib, Window: 10 * time.Second}})
	alice := w.register("alice")
	data := payload(largerThanSocketBuffers, 1)
	path := w.signedPath(alice, w.upload(alice, photoTo(day, w.newRoom(alice)), data))
	const slots = 32
	for range slots {
		go drip(w.stalledDownload(path))
	}
	if res := w.do(w.first, http.MethodHead, path, "", nil, nil); res.status != http.StatusTooManyRequests {
		t.Fatalf("with the drippers holding the network: %d, want 429", res.status)
	}

	platformtest.Eventually(t, "a slot of a dripper frees", func() bool {
		return w.do(w.first, http.MethodHead, path, "", nil, nil).status == http.StatusOK
	})

	res := w.do(w.first, http.MethodGet, path, "", nil, nil)
	if res.status != http.StatusOK || !bytes.Equal(res.body, data) {
		t.Fatalf("somebody else's download: %d, %d of %d bytes", res.status, len(res.body), len(data))
	}
}

func TestASlowDownloadThatPausesAsAProxyDoesGetsTheWholeObject(t *testing.T) {
	t.Parallel()
	w := newTunedWorld(t, media.Tuning{DownloadPace: platform.Pace{Rate: 256 << 10, Window: 3 * time.Second}})
	alice := w.register("alice")
	data := payload(2*largerThanSocketBuffers, 2)
	path := w.signedPath(alice, w.upload(alice, photoTo(day, w.newRoom(alice)), data))
	req, err := http.NewRequestWithContext(t.Context(), http.MethodGet, w.first.app.URL+path, nil)
	if err != nil {
		t.Fatal(err)
	}
	res, err := narrowClient(t).Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()

	got, err := io.ReadAll(&bursts{body: res.Body, burst: 3 * mib, pause: 2 * time.Second})

	if err != nil || !bytes.Equal(got, data) {
		t.Fatalf("got %d of %d bytes: %v", len(got), len(data), err)
	}
}
