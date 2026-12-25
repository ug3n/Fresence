//go:build linux

package main

import (
	"fmt"
	"slices"
	"strings"
)

func splitFlags(args []string, known []option) (positional []string, given map[string]string, err error) {
	given = map[string]string{}
	for len(args) > 0 {
		arg := args[0]
		args = args[1:]
		if arg == "--" {
			return append(positional, args...), given, nil
		}
		if !strings.HasPrefix(arg, "--") {
			positional = append(positional, arg)
			continue
		}
		name, operand, attached := strings.Cut(arg, "=")
		i := slices.IndexFunc(known, func(f option) bool { return f.name == name })
		switch {
		case i < 0:
			return nil, nil, fmt.Errorf("unknown flag %s", name)
		case known[i].operand == "" && attached:
			return nil, nil, fmt.Errorf("%s takes no value", name)
		case known[i].operand != "" && !attached:
			if len(args) == 0 {
				return nil, nil, fmt.Errorf("%s needs a value", name)
			}
			operand, args = args[0], args[1:]
		}
		given[name] = operand
	}
	return positional, given, nil
}
