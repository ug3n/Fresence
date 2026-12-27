//go:build linux

package main

import (
	"bufio"
	"errors"
	"fmt"
	"path/filepath"
	"strings"
	"time"

	"github.com/charmbracelet/x/ansi"
)

// Keep in agreement with ApiConsent.kt in client/apps/desktop.
const (
	consentRequest = "ALLOW_API"
	consentAsking  = "asking"
	consentAllowed = "allowed"
	consentRefused = "refused"
)

const (
	askingWithin = time.Second
	opensWithin  = 5 * time.Second
	opensPoll    = 50 * time.Millisecond
)

func withConsent(runtimeDir string, out output, show func() error) error {
	err := show()
	var unavailable *unavailableError
	if !errors.As(err, &unavailable) || !unavailable.askable {
		return err
	}
	if refusal := askConsent(filepath.Join(runtimeDir, appDir), out, err); refusal != nil {
		return refusal
	}
	return show()
}

func askConsent(dir string, out output, unasked error) error {
	conn, err := dial(launchSocketPath(dir, sharedTemp))
	if err != nil {
		return unasked
	}
	defer conn.Close()
	// An app older than this question reads until the connection closes and says nothing.
	if err := conn.SetDeadline(time.Now().Add(askingWithin)); err != nil {
		return err
	}
	if _, err := fmt.Fprintln(conn, consentRequest); err != nil {
		return unasked
	}
	replies := bufio.NewScanner(conn)
	if !replies.Scan() || replies.Text() != consentAsking {
		return unasked
	}
	if err := conn.SetDeadline(time.Time{}); err != nil {
		return err
	}

	colors := out.term.colors()
	waiting := colors.reply(colors.held, "Waiting", "Allow it in the Fresence window", "", "Ctrl-C to stop")
	if _, err := fmt.Fprint(out, waiting); err != nil {
		return err
	}
	answered := replies.Scan()
	if _, err := fmt.Fprint(out, ansi.CursorUp(strings.Count(waiting, "\n"))+"\r"+ansi.EraseScreenBelow); err != nil {
		return err
	}
	switch {
	case !answered:
		return lost(replies.Err())
	case replies.Text() == consentAllowed:
		return awaitAPI(filepath.Join(dir, apiSocket))
	case replies.Text() == consentRefused:
		return &unavailableError{reason: "not allowed in the Fresence window"}
	}
	return &unreadableError{cause: fmt.Errorf("consent %q", replies.Text())}
}

func awaitAPI(path string) error {
	for started := time.Now(); time.Since(started) < opensWithin; time.Sleep(opensPoll) {
		if conn, err := dial(path); err == nil {
			return conn.Close()
		}
	}
	return &unavailableError{reason: "the app allowed it and did not open the local API"}
}
