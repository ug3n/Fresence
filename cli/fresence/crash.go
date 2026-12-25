//go:build linux

package main

import (
	"fmt"
	"path/filepath"
	"runtime"
	"strings"
)

type crashError struct {
	cause any
	place string
}

func (e *crashError) Error() string { return fmt.Sprintf("crashed at %s: %v", e.place, e.cause) }

func guarded(work func() error) (err error) {
	defer func() {
		if cause := recover(); cause != nil {
			err = &crashError{cause: cause, place: panicPlace()}
		}
	}()
	return work()
}

func panicPlace() string {
	callers := make([]uintptr, 64)
	frames := runtime.CallersFrames(callers[:runtime.Callers(1, callers)])
	panicking := false
	for {
		frame, more := frames.Next()
		inRuntime := strings.HasPrefix(frame.Function, "runtime.")
		if panicking && !inRuntime {
			return fmt.Sprintf("%s:%d", filepath.Base(frame.File), frame.Line)
		}
		panicking = panicking || frame.Function == "runtime.gopanic"
		if !more {
			return "an unknown place"
		}
	}
}
