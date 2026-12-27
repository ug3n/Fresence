//go:build linux

package main

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"syscall"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	appDir        = "fresence"
	apiSocket     = "api.sock"
	launchSocket  = "desktop.sock"
	replyDeadline = 10 * time.Second
)

type refusedError struct{ reply protocol.ApiError }

func (e *refusedError) Error() string {
	return fmt.Sprintf("%s: %s", e.reply.Code, e.reply.Message)
}

type unavailableError struct {
	reason  string
	askable bool
}

func (e *unavailableError) Error() string { return e.reason }

type unreadableError struct{ cause error }

func (e *unreadableError) Error() string { return "unreadable reply: " + e.cause.Error() }

func (e *unreadableError) Unwrap() error { return e.cause }

func exchange(runtimeDir string, request any, handle func(ok json.RawMessage) error) error {
	return converse(runtimeDir, request, false, handle)
}

func stream(runtimeDir string, request any, handle func(ok json.RawMessage) error) error {
	return converse(runtimeDir, request, true, handle)
}

func converse(runtimeDir string, request any, endless bool, handle func(ok json.RawMessage) error) error {
	if err := checkRuntimeDir(runtimeDir); err != nil {
		return err
	}
	dir := filepath.Join(runtimeDir, appDir)
	conn, err := dial(filepath.Join(dir, apiSocket))
	if err != nil {
		return whyUnavailable(dir)
	}
	defer conn.Close()

	line, err := json.Marshal(request)
	if err != nil {
		return err
	}
	if err := conn.SetDeadline(time.Now().Add(replyDeadline)); err != nil {
		return err
	}
	// The app answers too_long and closes without reading the rest, so a failed write can still have a reply.
	_, writeErr := conn.Write(append(line, '\n'))

	replies := bufio.NewReader(conn)
	for {
		line, err := replies.ReadBytes('\n')
		if err != nil {
			return lost(errors.Join(writeErr, err))
		}
		ok, err := okBody(line)
		if err != nil {
			return err
		}
		if err := handle(ok); err != nil {
			return err
		}
		if !endless {
			return nil
		}
		if err := conn.SetDeadline(time.Time{}); err != nil {
			return err
		}
	}
}

func okBody(line []byte) (json.RawMessage, error) {
	var reply struct {
		Ok  json.RawMessage
		Err *protocol.ApiError
	}
	if err := decode(line, &reply); err != nil {
		return nil, err
	}
	if reply.Err != nil {
		if reply.Err.Code == protocol.ApiErrorCodeOff {
			return nil, &unavailableError{reason: "the local API is off"}
		}
		return nil, &refusedError{reply: *reply.Err}
	}
	if reply.Ok == nil {
		return nil, &unreadableError{cause: errors.New("neither Ok nor Err")}
	}
	return reply.Ok, nil
}

func decode(data []byte, into any) error {
	if err := json.Unmarshal(data, into); err != nil {
		return &unreadableError{cause: err}
	}
	return nil
}

func checkRuntimeDir(path string) error {
	if path == "" {
		return &unavailableError{reason: "XDG_RUNTIME_DIR is not set, the local API needs it"}
	}
	info, err := os.Stat(path) //nolint:gosec // the path is the user's own XDG_RUNTIME_DIR
	if err != nil {
		return &unavailableError{reason: fmt.Sprintf("XDG_RUNTIME_DIR: %v", err)}
	}
	if !ownedByUser(info) {
		return &unavailableError{reason: "XDG_RUNTIME_DIR belongs to another user"}
	}
	return nil
}

func dial(path string) (net.Conn, error) {
	var dialer net.Dialer
	ctx, cancel := context.WithTimeout(context.Background(), replyDeadline)
	defer cancel()
	return dialer.DialContext(ctx, "unix", path)
}

const (
	maxSocketPath = 100
	sharedTemp    = "/tmp"
)

// The app picks the same path (linux/XdgDirs.kt); the two change together.
func launchSocketPath(dir, shared string) string {
	path := filepath.Join(dir, launchSocket)
	if len(path) <= maxSocketPath {
		return path
	}
	private := filepath.Join(shared, fmt.Sprintf("%s-%d", appDir, os.Getuid()))
	info, err := os.Lstat(private)
	if err != nil || !info.IsDir() || !ownedByUser(info) {
		return path
	}
	sum := sha256.Sum256([]byte(dir))
	return filepath.Join(private, hex.EncodeToString(sum[:8])+".sock")
}

func ownedByUser(info os.FileInfo) bool {
	stat, ok := info.Sys().(*syscall.Stat_t)
	return ok && int(stat.Uid) == os.Getuid()
}

func whyUnavailable(dir string) error {
	conn, err := dial(launchSocketPath(dir, sharedTemp))
	if err != nil {
		return &unavailableError{reason: "the app is not running"}
	}
	defer conn.Close()
	// An empty line is a launch request the app ignores.
	_, _ = conn.Write([]byte("\n"))
	return &unavailableError{
		reason:  "the local API is off (turn it on in Settings > Advanced > Local API) or the app is waiting for the keyring",
		askable: true,
	}
}

// The app says "off" before it closes on purpose, so a drop is the app closing or dying. desktop.sock is not asked
// here: a dying app can still accept on it.
func lost(cause error) error {
	if errors.Is(cause, os.ErrDeadlineExceeded) {
		return &unavailableError{reason: "no reply from the app"}
	}
	return &unavailableError{reason: "the app closed the connection"}
}
