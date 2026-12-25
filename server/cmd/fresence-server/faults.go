//go:build faults

package main

import "github.com/ug3n/Fresence/server/internal/platform/faultinject"

func init() { modules = append(modules, faultinject.Module) }
