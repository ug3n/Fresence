package platform

import (
	"bufio"
	"context"
	"errors"
	"io"
	"log/slog"
	"net"
	"net/http"
	"testing"
	"time"
)

type blockingHandler struct {
	entered chan struct{}
	release chan struct{}
}

func newBlockingHandler() *blockingHandler {
	return &blockingHandler{entered: make(chan struct{}), release: make(chan struct{})}
}

func (h *blockingHandler) ServeHTTP(w http.ResponseWriter, _ *http.Request) {
	close(h.entered)
	<-h.release
	_, _ = io.WriteString(w, "done")
}

func startServer(t *testing.T, timeout time.Duration, handler http.Handler) *HTTPServer {
	t.Helper()
	cfg := Config{Addr: "127.0.0.1:0", ShutdownTimeout: timeout}
	s := NewHTTPServer(cfg, slog.New(slog.DiscardHandler), handler, nil)
	if err := s.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	return s
}

func get(t *testing.T, url string) (*http.Response, error) {
	t.Helper()
	req, err := http.NewRequestWithContext(context.Background(), http.MethodGet, url, nil)
	if err != nil {
		t.Fatal(err)
	}
	return http.DefaultClient.Do(req)
}

func TestStopWaitsForRequestInFlight(t *testing.T) {
	t.Parallel()
	handler := newBlockingHandler()
	s := startServer(t, 5*time.Second, handler)
	url := "http://" + s.Addr().String()

	type result struct {
		body string
		err  error
	}
	inFlight := make(chan result, 1)
	go func() {
		resp, err := get(t, url)
		if err != nil {
			inFlight <- result{err: err}
			return
		}
		defer resp.Body.Close()
		body, err := io.ReadAll(resp.Body)
		inFlight <- result{body: string(body), err: err}
	}()
	<-handler.entered

	stopped := make(chan error, 1)
	go func() { stopped <- s.Stop(context.Background()) }()

	time.Sleep(50 * time.Millisecond)
	select {
	case err := <-stopped:
		t.Fatalf("Stop returned before the request finished: %v", err)
	default:
	}
	if resp, err := get(t, url); err == nil {
		resp.Body.Close()
		t.Fatal("a new request after Stop was served")
	}

	close(handler.release)
	if r := <-inFlight; r.err != nil || r.body != "done" {
		t.Fatalf("in-flight request: body %q, err %v", r.body, r.err)
	}
	if err := <-stopped; err != nil {
		t.Fatalf("Stop: %v", err)
	}
}

func TestIdleKeepAliveConnectionIsClosedButARunningRequestIsNot(t *testing.T) {
	t.Parallel()
	slow := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/slow" {
			time.Sleep(600 * time.Millisecond)
		}
		_, _ = io.WriteString(w, "ok")
	})
	s := NewHTTPServer(Config{Addr: "127.0.0.1:0", ShutdownTimeout: time.Second, IdleTimeout: 200 * time.Millisecond}, slog.New(slog.DiscardHandler), slow, nil)
	if err := s.Start(t.Context()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = s.Stop(context.Background()) })

	conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", s.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	reader := bufio.NewReader(conn)
	for _, path := range []string{"/slow", "/"} {
		if _, err := io.WriteString(conn, "GET "+path+" HTTP/1.1\r\nHost: x\r\n\r\n"); err != nil {
			t.Fatal(err)
		}
		resp, err := http.ReadResponse(reader, nil)
		if err != nil {
			t.Fatalf("%s: %v", path, err)
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
	}
	_ = conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	if _, err := reader.ReadByte(); !errors.Is(err, io.EOF) {
		t.Fatalf("an idle connection after 2 s: %v, want the server to close it", err)
	}
}

func TestStopGivesUpAfterTimeout(t *testing.T) {
	t.Parallel()
	handler := newBlockingHandler()
	t.Cleanup(func() { close(handler.release) })
	s := startServer(t, 100*time.Millisecond, handler)

	go func() {
		if resp, err := get(t, "http://"+s.Addr().String()); err == nil {
			resp.Body.Close()
		}
	}()
	<-handler.entered

	start := time.Now()
	if err := s.Stop(context.Background()); err == nil {
		t.Fatal("Stop returned nil with a request still running")
	}
	if elapsed := time.Since(start); elapsed > time.Second {
		t.Fatalf("Stop took %s, want about the 100ms shutdown timeout", elapsed)
	}
}
