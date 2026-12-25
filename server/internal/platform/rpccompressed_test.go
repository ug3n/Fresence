package platform_test

import (
	"bytes"
	"compress/gzip"
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"testing"
	"time"

	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/types/known/wrapperspb"

	"github.com/ug3n/Fresence/protocol/go/gen/fresence/identity/v1/identityv1connect"
	"github.com/ug3n/Fresence/server/internal/platform/platformtest"
)

// zipped is a gRPC message of size bytes as our clients send it, gzip in an envelope.
func zipped(t *testing.T, size int) []byte {
	t.Helper()
	message, err := proto.Marshal(&wrapperspb.BytesValue{Value: make([]byte, size)})
	if err != nil {
		t.Fatal(err)
	}
	var packed bytes.Buffer
	writer := gzip.NewWriter(&packed)
	if _, err := writer.Write(message); err != nil {
		t.Fatal(err)
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return append(binary.BigEndian.AppendUint32([]byte{1}, uint32(packed.Len())), packed.Bytes()...) //nolint:gosec // a few KiB
}

func grpcRequest(t *testing.T, app *platformtest.TestApp, token string, body io.Reader) *http.Request {
	t.Helper()
	req, err := http.NewRequestWithContext(t.Context(), http.MethodPost,
		app.ListenURL+identityv1connect.AccountServicePublishKeyPackagesProcedure, body)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("Content-Type", "application/grpc")
	req.Header.Set("Grpc-Encoding", "gzip")
	req.Header.Set("Te", "trailers")
	return req
}

func overHTTP2() *http.Client {
	protocols := new(http.Protocols)
	protocols.SetUnencryptedHTTP2(true)
	return &http.Client{Transport: &http.Transport{Protocols: protocols}}
}

// A peer that never ends the request keeps the unpacked message in the server.
func TestAStalledCompressedRequestIsChargedItsUnpackedSize(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	client, message := overHTTP2(), zipped(t, 4<<20-16)
	// Two first requests dial a connection each, and Go's Shutdown waits for an idle one that it did not see in time.
	first, err := client.Do(grpcRequest(t, app, "a1", bytes.NewReader(zipped(t, 0))))
	if err != nil {
		t.Fatal(err)
	}
	_, _ = io.Copy(io.Discard, first.Body)
	_ = first.Body.Close()
	refused := make(chan struct{}, 2)
	// An account has room for one of the largest messages, so of two unended ones at least one is refused.
	for range 2 {
		body, write := io.Pipe()
		t.Cleanup(func() { _ = write.Close() })
		req := grpcRequest(t, app, "a0", body)
		go func() {
			if res, err := client.Do(req); err == nil {
				_ = res.Body.Close()
				refused <- struct{}{}
			}
		}()
		go func() { _, _ = write.Write(message) }()
	}
	select {
	case <-refused:
	case <-time.After(15 * time.Second):
		t.Fatal("two stalled messages of 4 MiB of one account are both held")
	}
}

func TestACompressedRequestIsServed(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	for _, size := range []int{0, 1 << 10, 1 << 20} {
		res, err := overHTTP2().Do(grpcRequest(t, app, "a0", bytes.NewReader(zipped(t, size))))
		if err != nil {
			t.Fatal(err)
		}
		_, _ = io.Copy(io.Discard, res.Body)
		_ = res.Body.Close()
		if status := res.Trailer.Get("Grpc-Status") + res.Header.Get("Grpc-Status"); status != "0" {
			t.Fatalf("a message of %d bytes: grpc-status %q", size, status)
		}
	}
}

func TestARequestIsRefusedAsSoonAsItGoesOnPastItsMessage(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	long, err := proto.Marshal(&wrapperspb.BytesValue{Value: make([]byte, 64<<10)})
	if err != nil {
		t.Fatal(err)
	}
	for contentType, first := range map[string][]byte{
		"application/grpc":       zipped(t, 0),
		"application/grpc+proto": make([]byte, 5),
		"Application/gRPC":       append(binary.BigEndian.AppendUint32([]byte{0}, uint32(len(long))), long...), //nolint:gosec // 64 KiB
	} {
		t.Run(contentType, func(t *testing.T) {
			t.Parallel()
			body, write := io.Pipe()
			t.Cleanup(func() { _ = write.Close() })
			go func() { _, _ = write.Write(append(first, zipped(t, 4<<20-16)[:5]...)) }()
			answered := make(chan string, 1)
			req := grpcRequest(t, app, "a0", body)
			req.Header.Set("Content-Type", contentType)
			go func() {
				if res, err := overHTTP2().Do(req); err == nil {
					_, _ = io.Copy(io.Discard, res.Body)
					_ = res.Body.Close()
					answered <- res.Trailer.Get("Grpc-Status") + res.Header.Get("Grpc-Status")
				}
			}()
			select {
			case status := <-answered:
				if status != "12" {
					t.Fatalf("grpc-status %q, want unimplemented", status)
				}
			case <-time.After(15 * time.Second):
				t.Fatal("the server waits for a second message")
			}
		})
	}
}

// Nothing of ours compresses a whole body or a Connect stream, and neither could be charged its unpacked size.
func TestARequestWithACompressedBodyIsRefusedBeforeItArrives(t *testing.T) {
	t.Parallel()
	app := bodyApp(t, 30*time.Second, 0)
	for header, contentType := range map[string]string{
		"Content-Encoding":         "application/proto",
		"Connect-Content-Encoding": "application/connect+proto",
	} {
		conn, err := new(net.Dialer).DialContext(t.Context(), "tcp", strings.TrimPrefix(app.ListenURL, "http://"))
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { _ = conn.Close() })
		_, _ = fmt.Fprintf(conn, "POST %s HTTP/1.1\r\nHost: x\r\nContent-Type: %s\r\nAuthorization: Bearer a0\r\n"+
			"%s: gzip\r\nContent-Length: 1024\r\n\r\n", identityv1connect.AccountServicePublishKeyPackagesProcedure, contentType, header)
		if status := answer(t, conn, 5*time.Second); status == 0 {
			t.Errorf("%s: a stalled compressed body was not answered", header)
		}
	}
}
