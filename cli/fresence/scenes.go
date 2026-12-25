//go:build linux

package main

import (
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"time"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

// The clocks a scene text may hold are in protocol/scene.md.
var sceneClock = regexp.MustCompile(`\{(until|since):(\d+):(ms|hm|d)\}`)

func sceneRow(tile protocol.ApiTile, now time.Time) row {
	r := row{label: customTileName(tile, "tile"), text: "custom tile", stale: isSet(tile.Stale)}
	if tile.Scene == nil {
		return r
	}
	texts := sceneTexts(tile.Scene.Nodes, now)
	if len(texts) > 1 && strings.EqualFold(texts[0], r.label) {
		texts = texts[1:]
	}
	if len(texts) > 0 {
		r.text, r.detail = texts[0], strings.Join(texts[1:], " · ")
	}
	return r
}

func customTileName(tile protocol.ApiTile, fallback string) string {
	return orElse(tile.Label, orElse(tile.Name, fallback))
}

func sceneTexts(nodes []protocol.ApiSceneNode, now time.Time) []string {
	var texts []string
	for _, node := range nodes {
		if node.Text != nil {
			if text := strings.TrimSpace(withClocks(str(node.Text.Text), now)); text != "" {
				texts = append(texts, text)
			}
		}
		if node.Group != nil {
			texts = append(texts, sceneTexts(node.Group.Children, now)...)
		}
	}
	return texts
}

func withClocks(text string, now time.Time) string {
	return sceneClock.ReplaceAllStringFunc(text, func(clock string) string {
		parts := sceneClock.FindStringSubmatch(clock)
		at, err := strconv.ParseInt(parts[2], 10, 64)
		if err != nil {
			return clock
		}
		passed := now.Sub(time.UnixMilli(at))
		if parts[1] == "until" {
			passed = -passed
		}
		return clockText(max(passed, 0), parts[3])
	})
}

func clockText(d time.Duration, form string) string {
	total := int(d / time.Second)
	switch form {
	case "ms":
		return fmt.Sprintf("%d:%02d", total/60, total%60)
	case "hm":
		return fmt.Sprintf("%d:%02d", total/3600, total/60%60)
	}
	const day = 24 * 60 * 60
	return strconv.Itoa((total + day - 1) / day)
}
