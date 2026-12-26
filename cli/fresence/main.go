//go:build linux

// Command fresence talks to the local API of the desktop app: it writes one request
// line to api.sock and prints the reply. The JSON is protocol/json/schema/local_api.json.
package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"strings"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	exitOK = iota
	exitRefused
	exitUsage
	exitNoSocket
)

type command func(runtimeDir string, out output) error

func ask(request any, show func(out output, ok json.RawMessage) error) command {
	return func(runtimeDir string, out output) error {
		return exchange(runtimeDir, request, func(ok json.RawMessage) error { return show(out, ok) })
	}
}

func main() {
	os.Exit(run(os.Args[1:], os.Getenv("XDG_RUNTIME_DIR"), openOutput(os.Stdout), openOutput(os.Stderr)))
}

func run(args []string, runtimeDir string, stdout, stderr output) int {
	if len(args) > 0 && args[0] == completeCommand {
		complete(runtimeDir, args[1:], stdout)
		return exitOK
	}
	cmd, err := parse(args)
	if err != nil {
		fmt.Fprint(stderr, usageReply(stderr, args[0], err))
		return exitUsage
	}
	err = guarded(func() error { return cmd(runtimeDir, stdout) })
	if err == nil {
		return exitOK
	}
	fmt.Fprint(stderr, errorReply(stderr, args, err))
	var unavailable *unavailableError
	if errors.As(err, &unavailable) {
		return exitNoSocket
	}
	return exitRefused
}

func parse(args []string) (command, error) {
	if topic, asked := helpTopic(args); asked {
		return parseHelp(topic)
	}
	name, rest := args[0], args[1:]
	switch name {
	case "get", "watch":
		return parseRead(name, rest)
	case "version", "--version":
		return parseBare(name, rest, showVersion)
	case "doctor":
		return parseBare(name, rest, ask(protocol.ApiRequest{Doctor: &protocol.ApiEmpty{}}, printDoctor))
	case "act":
		return parseAct(rest)
	case "set":
		return parseSet(rest)
	case "clear":
		if len(rest) != 1 {
			return nil, errors.New("clear takes a name")
		}
		return ask(protocol.ApiRequest{Clear: &protocol.ApiClear{Name: rest[0]}}, func(out output, _ json.RawMessage) error {
			return printCleared(out, rest[0])
		}), nil
	}
	return nil, fmt.Errorf("unknown command %q", name)
}

func parseHelp(topic string) (command, error) {
	plain, err := helpText(topic)
	if err != nil {
		return nil, err
	}
	return func(_ string, out output) error {
		text := plain
		if out.term != nil {
			text = helpScreen(topic, out.term)
		}
		_, err := fmt.Fprint(out, text)
		return err
	}, nil
}

func parseBare(name string, args []string, cmd command) (command, error) {
	if len(args) != 0 {
		return nil, fmt.Errorf("%s takes no arguments", strings.TrimPrefix(name, "--"))
	}
	return cmd, nil
}

func parseRead(name string, args []string) (command, error) {
	positional, given, err := splitFlags(args, readFlags)
	if err != nil {
		return nil, err
	}
	if len(positional) > 0 {
		return nil, fmt.Errorf("%s takes only --json, --scenes and --pictures", name)
	}
	_, asJSON := given["--json"]
	_, scenes := given["--scenes"]
	_, pictures := given["--pictures"]
	return func(runtimeDir string, out output) error {
		drawn := out.term != nil && !asJSON
		read := &protocol.ApiRead{}
		if scenes || drawn {
			read.Scenes = new(true)
		}
		if pictures {
			read.Pictures = new(true)
		}
		switch {
		case name == "get" && drawn:
			return withConsent(runtimeDir, out, func() error { return getScreen(runtimeDir, read, out) })
		case name == "get":
			return ask(protocol.ApiRequest{Get: read}, printJSON)(runtimeDir, out)
		case drawn:
			return withConsent(runtimeDir, out, func() error { return watchScreen(runtimeDir, read, out) })
		}
		return stream(runtimeDir, protocol.ApiRequest{Watch: read}, func(ok json.RawMessage) error { return printJSON(out, ok) })
	}, nil
}
