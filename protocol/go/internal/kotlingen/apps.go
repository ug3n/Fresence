package main

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"strings"
)

type catalogApp struct {
	ID             string   `json:"id"`
	Name           string   `json:"name"`
	Player         string   `json:"player"`
	MusicOnly      bool     `json:"music_only"`
	Tile           string   `json:"tile"`
	TileNames      []string `json:"tile_names"`
	Android        []string `json:"android"`
	Desktop        []string `json:"desktop"`
	Smtc           []string `json:"smtc"`
	WindowClasses  []string `json:"window_classes"`
	Sites          []string `json:"sites"`
	MprisPrefix    string   `json:"mpris_prefix"`
	PlayerContains string   `json:"player_contains"`
}

var (
	playerKinds = set("music", "video")
	appTiles    = set("code", "web", "chat", "game", "music")
)

const catalogTypes = `@Serializable
enum class PlayerKind {
    @SerialName("music") MUSIC,
    @SerialName("video") VIDEO,
}

@Serializable
enum class AppTile {
    @SerialName("code") CODE,
    @SerialName("web") WEB,
    @SerialName("chat") CHAT,
    @SerialName("game") GAME,
    @SerialName("music") MUSIC,
}

@Serializable
data class KnownApp(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("player") val player: PlayerKind? = null,
    @SerialName("music_only") val musicOnly: Boolean = false,
    @SerialName("tile") val tile: AppTile? = null,
    @SerialName("tile_names") val tileNames: List<String> = emptyList(),
    @SerialName("android") val android: List<String> = emptyList(),
    @SerialName("desktop") val desktop: List<String> = emptyList(),
    @SerialName("smtc") val smtc: List<String> = emptyList(),
    @SerialName("window_classes") val windowClasses: List<String> = emptyList(),
    @SerialName("sites") val sites: List<String> = emptyList(),
    @SerialName("mpris_prefix") val mprisPrefix: String? = null,
    @SerialName("player_contains") val playerContains: String? = null,
)
`

func appCatalogDecl(path string) (string, error) {
	apps, err := readAppCatalog(path)
	if err != nil {
		return "", fmt.Errorf("%s: %w", path, err)
	}
	var b strings.Builder
	b.WriteString(catalogTypes + "\nval APP_CATALOG: List<KnownApp> = listOf(\n")
	for _, app := range apps {
		fmt.Fprintf(&b, "    KnownApp(\n        %s,\n        %s,\n", kotlinString(app.ID), kotlinString(app.Name))
		app.writeOptional(&b)
		b.WriteString("    ),\n")
	}
	b.WriteString(")\n")
	return b.String(), nil
}

func readAppCatalog(path string) ([]catalogApp, error) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.DisallowUnknownFields()
	var apps []catalogApp
	if err := decoder.Decode(&apps); err != nil {
		return nil, err
	}
	previous := ""
	for _, app := range apps {
		if app.ID <= previous {
			return nil, fmt.Errorf("id %q: ids must be unique, not empty and sorted", app.ID)
		}
		previous = app.ID
		if _, ok := playerKinds[app.Player]; app.Player != "" && !ok {
			return nil, fmt.Errorf("id %q: unknown player %q", app.ID, app.Player)
		}
		if _, ok := appTiles[app.Tile]; app.Tile != "" && !ok {
			return nil, fmt.Errorf("id %q: unknown tile %q", app.ID, app.Tile)
		}
	}
	return apps, nil
}

func (app catalogApp) writeOptional(b *strings.Builder) {
	if app.Player != "" {
		fmt.Fprintf(b, "        player = PlayerKind.%s,\n", strings.ToUpper(app.Player))
	}
	if app.MusicOnly {
		b.WriteString("        musicOnly = true,\n")
	}
	if app.Tile != "" {
		fmt.Fprintf(b, "        tile = AppTile.%s,\n", strings.ToUpper(app.Tile))
	}
	for _, field := range []struct {
		name   string
		values []string
	}{
		{"tileNames", app.TileNames},
		{"android", app.Android},
		{"desktop", app.Desktop},
		{"smtc", app.Smtc},
		{"windowClasses", app.WindowClasses},
		{"sites", app.Sites},
	} {
		if len(field.values) == 0 {
			continue
		}
		quoted := make([]string, len(field.values))
		for i, value := range field.values {
			quoted[i] = kotlinString(value)
		}
		fmt.Fprintf(b, "        %s = listOf(%s),\n", field.name, strings.Join(quoted, ", "))
	}
	if app.MprisPrefix != "" {
		fmt.Fprintf(b, "        mprisPrefix = %s,\n", kotlinString(app.MprisPrefix))
	}
	if app.PlayerContains != "" {
		fmt.Fprintf(b, "        playerContains = %s,\n", kotlinString(app.PlayerContains))
	}
}
