// Command fresence-helper serves the Windows APIs the desktop app does not reach
// from the JVM: SMTC media sessions and the Start menu apps. JSON lines on stdin
// and stdout, logs on stderr, exit 0 on EOF.
package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"os"
	"sync"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	maxRequestLine = 1 << 20

	mediaSessionsTimeout = 2 * time.Second
	installedAppsTimeout = 30 * time.Second
)

var errInvalid = errors.New("invalid argument")

type sources interface {
	MediaSessions(ctx context.Context) (protocol.HelperResult, error)
	InstalledApps(ctx context.Context, icons bool) ([]protocol.HelperApp, error)
	MediaChanges() <-chan struct{}
}

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stderr, nil)))
	if err := serve(context.Background(), newSources(slog.Default()), os.Stdin, os.Stdout); err != nil {
		slog.Error("helper_input_failed", "error", err)
		os.Exit(1)
	}
}

func serve(ctx context.Context, src sources, in io.Reader, out io.Writer) error {
	var requests sync.WaitGroup
	defer requests.Wait()
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	w := &replyWriter{out: out}
	requests.Go(func() { forwardMediaChanges(ctx, src.MediaChanges(), w) })

	scanner := bufio.NewScanner(in)
	scanner.Buffer(make([]byte, 0, 4096), maxRequestLine)
	for scanner.Scan() {
		var req protocol.HelperRequest
		if err := json.Unmarshal(scanner.Bytes(), &req); err != nil {
			slog.WarnContext(ctx, "helper_request_invalid", "error", err)
			continue
		}
		requests.Go(func() { w.write(reply(ctx, src, req)) })
	}
	return scanner.Err()
}

func forwardMediaChanges(ctx context.Context, changes <-chan struct{}, w *replyWriter) {
	for {
		select {
		case <-changes:
			w.write(protocol.HelperEvent{Event: protocol.HelperEventEventMediaChanged})
		case <-ctx.Done():
			return
		}
	}
}

func reply(ctx context.Context, src sources, req protocol.HelperRequest) protocol.HelperReply {
	timeout := timeoutOf(req.Method)
	ctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	result, err := handle(ctx, src, req)
	if errors.Is(err, context.DeadlineExceeded) {
		slog.WarnContext(ctx, "helper_request_timed_out", "method", req.Method, "timeout", timeout)
	}
	if err != nil {
		return protocol.HelperReply{ID: req.ID, Error: wireError(err)}
	}
	return protocol.HelperReply{ID: req.ID, Result: &result}
}

func timeoutOf(method protocol.HelperRequestMethod) time.Duration {
	if method == protocol.HelperRequestMethodInstalledApps {
		return installedAppsTimeout
	}
	return mediaSessionsTimeout
}

func handle(ctx context.Context, src sources, req protocol.HelperRequest) (protocol.HelperResult, error) {
	switch req.Method {
	case protocol.HelperRequestMethodMediaSessions:
		return src.MediaSessions(ctx)
	case protocol.HelperRequestMethodInstalledApps:
		icons := req.Params != nil && req.Params.Icons != nil && *req.Params.Icons
		apps, err := src.InstalledApps(ctx, icons)
		if err != nil {
			return protocol.HelperResult{}, err
		}
		return protocol.HelperResult{Apps: apps}, nil
	}
	return protocol.HelperResult{}, fmt.Errorf("%w: unknown method %s", errInvalid, req.Method)
}

func wireError(err error) *protocol.LocalError {
	msg := err.Error()
	name := protocol.LocalErrorNameFailed
	if errors.Is(err, errInvalid) {
		name = protocol.LocalErrorNameInvalid
	}
	return &protocol.LocalError{Name: name, Message: &msg}
}

type replyWriter struct {
	mu  sync.Mutex
	out io.Writer
}

func (w *replyWriter) write(line any) {
	data, err := json.Marshal(line)
	if err != nil {
		slog.Error("helper_marshal_reply_failed", "error", err)
		return
	}
	data = append(data, '\n')
	w.mu.Lock()
	defer w.mu.Unlock()
	if _, err := w.out.Write(data); err != nil {
		slog.Warn("helper_write_reply_failed", "error", err)
	}
}
