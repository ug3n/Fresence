package protocol

import (
	_ "embed"
	"encoding/json"
)

//go:embed hide_packs.json
var hidePacksJSON []byte

var HidePacks = mustDecodeHidePacks()

func mustDecodeHidePacks() map[string][]string {
	var packs map[string][]string
	if err := json.Unmarshal(hidePacksJSON, &packs); err != nil {
		panic("protocol: hide_packs.json: " + err.Error())
	}
	return packs
}
