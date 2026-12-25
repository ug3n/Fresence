//go:build linux

package main

import (
	"encoding/json"
	"errors"
	"fmt"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

// Set by the linker in client/apps/desktop/build.gradle.kts.
var version = "dev"

func showVersion(runtimeDir string, out output) error {
	text := "fresence " + version + "\n"
	if app, err := appVersion(runtimeDir); err == nil {
		text += "app " + printableText(app) + "\n"
	}
	_, err := fmt.Fprint(out, text)
	return err
}

func appVersion(runtimeDir string) (string, error) {
	var result protocol.ApiResult
	err := exchange(runtimeDir, protocol.ApiRequest{Version: &protocol.ApiEmpty{}}, func(ok json.RawMessage) error {
		return decode(ok, &result)
	})
	if err != nil {
		return "", err
	}
	if result.Version == nil {
		return "", errors.New("no version in the reply")
	}
	return *result.Version, nil
}
