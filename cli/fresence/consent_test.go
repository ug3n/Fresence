//go:build linux

package main

import (
	"bufio"
	"io"
	"net"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/charmbracelet/x/ansi"
)

func appAsked(t *testing.T, dir string, answer func(conn net.Conn)) {
	t.Helper()
	listener, err := new(net.ListenConfig).Listen(t.Context(), "unix", filepath.Join(dir, appDir, launchSocket))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			if line, _ := bufio.NewReader(conn).ReadString('\n'); line == consentRequest+"\n" {
				answer(conn)
			}
			conn.Close()
		}
	}()
}

func getInTerminal(dir string) (code int, stdout, stderr string) {
	var out, errOut strings.Builder
	screen := testTerminal(90)
	code = run([]string{"get"}, dir, output{Writer: &out, term: screen}, output{Writer: &errOut, term: screen})
	return code, ansi.Strip(out.String()), ansi.Strip(errOut.String())
}

func TestGetGoesOnOnceItIsAllowedInTheApp(t *testing.T) {
	t.Parallel()
	dir := shortRuntimeDir(t)
	appAsked(t, dir, func(conn net.Conn) {
		io.WriteString(conn, consentAsking+"\n")
		listen(t, dir, apiSocket)
		io.WriteString(conn, consentAllowed+"\n")
	})
	code, stdout, stderr := getInTerminal(dir)
	if !strings.Contains(stdout, "Allow it in the Fresence window") {
		t.Errorf("the wait was not shown: %q", stdout)
	}
	if strings.Contains(stderr, "local API is off") || strings.Contains(stderr, "not allowed") {
		t.Errorf("exit %d after the consent: %q", code, stderr)
	}
}

func TestARefusalInTheAppEndsTheCommand(t *testing.T) {
	t.Parallel()
	dir := shortRuntimeDir(t)
	appAsked(t, dir, func(conn net.Conn) { io.WriteString(conn, consentAsking+"\n"+consentRefused+"\n") })
	code, _, stderr := getInTerminal(dir)
	if code != exitNoSocket || !strings.Contains(stderr, "ot allowed in the Fresence window") {
		t.Fatalf("%d %q", code, stderr)
	}
}

func TestAnAppThatCannotAskLeavesThePathToTheSwitch(t *testing.T) {
	t.Parallel()
	dir := shortRuntimeDir(t)
	appAsked(t, dir, func(conn net.Conn) { io.Copy(io.Discard, conn) })
	started := time.Now()
	code, stdout, stderr := getInTerminal(dir)
	if code != exitNoSocket || !strings.Contains(stderr, "Settings > Advanced > Local API") || strings.Contains(stdout, "Waiting") {
		t.Fatalf("%d %q %q", code, stdout, stderr)
	}
	if took := time.Since(started); took > 3*askingWithin {
		t.Errorf("an app that cannot ask was waited for %v", took)
	}
}

func TestAPipeDoesNotAskInTheApp(t *testing.T) {
	t.Parallel()
	for _, args := range [][]string{{"get"}, {"watch"}, {"set", "build", "passed"}} {
		dir := shortRuntimeDir(t)
		asked := make(chan struct{}, 1)
		appAsked(t, dir, func(net.Conn) { asked <- struct{}{} })
		if got := invoke(dir, args...); got.code != exitNoSocket {
			t.Errorf("%v: %+v", args, got)
		}
		if len(asked) > 0 {
			t.Errorf("%v opened the question", args)
		}
	}
}
