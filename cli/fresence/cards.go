//go:build linux

package main

import (
	"fmt"
	"image"
	"image/color"
	"slices"
	"strings"
	"time"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/x/ansi"
	"github.com/charmbracelet/x/mosaic"
	"golang.org/x/image/draw"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	gridColumns = 4
	pitchCells  = 9
	pitchRows   = 5
	gridCells   = gridColumns*pitchCells - 1
	cardCells   = gridCells + 2
	cardGap     = 2
	blockPixels = 2
	brightTone  = 0.45
	quietStep   = 1
)

// What a screen shows: text lines and the pictures over them.
type board struct {
	lines    []string
	pictures []tea.Image
}

func (b *board) add(other board, x, y int) {
	for _, picture := range other.pictures {
		picture.X += x
		picture.Y += y
		b.pictures = append(b.pictures, picture)
	}
}

type scene struct {
	colors  palette
	now     time.Time
	width   int
	blocks  bool
	gallery *gallery
	waiting bool
	arrived map[string]float64
}

func (s scene) board(rooms []protocol.ApiRoom) board {
	if !s.blocks || s.width < cardCells {
		return board{lines: roomLines(rooms, s.width, s.colors, s.now)}
	}
	if len(rooms) == 0 {
		return board{lines: []string{s.colors.quiet().Render(noRooms)}}
	}
	columns := (s.width + cardGap) / (cardCells + cardGap)
	var all board
	for i, room := range rooms {
		if i > 0 {
			all.lines = append(all.lines, "")
		}
		all.lines = append(all.lines, roomTitle(room, s.width, s.colors))
		tones := personTones(room.People, len(s.colors.people))
		for start := 0; start < len(room.People); start += columns {
			end := min(start+columns, len(room.People))
			blocks := make([]string, 0, 2*columns)
			for j, person := range room.People[start:end] {
				card := s.card(person, s.colors.people[tones[start+j]])
				all.add(card, j*(cardCells+cardGap), len(all.lines))
				if j > 0 {
					blocks = append(blocks, strings.Repeat(" ", cardGap))
				}
				blocks = append(blocks, strings.Join(card.lines, "\n"))
			}
			row := lipgloss.JoinHorizontal(lipgloss.Top, blocks...)
			all.lines = append(all.lines, strings.Split(row, "\n")...)
		}
	}
	return all
}

func (s scene) card(person protocol.ApiPerson, tone color.Color) board {
	panel := lipgloss.NewStyle().Background(s.colors.panel)
	tiles := shownTiles(person, s.now)
	places := packed(tiles)

	var body board
	if len(tiles) > 0 {
		if pictures, ready := s.pictured(tiles, places); ready {
			body = pictures
		} else {
			body = s.painted(tiles, places)
		}
	}

	card := board{lines: []string{
		panelEdge("▄", cardCells, s.colors.panel),
		panel.Width(cardCells).Render(s.cardTitle(person, tone, panel)),
	}}
	if len(body.lines) > 0 {
		card.lines = append(card.lines, panel.Render(strings.Repeat(" ", cardCells)))
	}
	card.add(body, 1, len(card.lines))
	side := panel.Render(" ")
	for _, line := range body.lines {
		card.lines = append(card.lines, side+line+side)
	}
	card.lines = append(card.lines, panelEdge("▀", cardCells, s.colors.panel))
	if s.gallery.draws() {
		card.pictures = append(card.pictures,
			tea.Image{Image: s.gallery.edge(cardCells, true), Width: cardCells, Height: 1, Fit: tea.FitStretch},
			tea.Image{Image: s.gallery.edge(cardCells, false), Y: len(card.lines) - 1, Width: cardCells, Height: 1, Fit: tea.FitStretch})
	}
	return card
}

func (s scene) cardTitle(person protocol.ApiPerson, tone color.Color, panel lipgloss.Style) string {
	if !person.Online || isSet(person.Sealed) {
		tone = s.colors.muted
	}
	status, statusTone := statusText(person), s.colors.muted
	if _, fresh := s.arrived[person.ID]; fresh {
		status, statusTone = "new photo", s.colors.good
	}
	name, status := fit(person.Name, " "+status, cardCells-4)
	return panel.Render("  ") + panel.Bold(true).Foreground(tone).Render(name) + panel.Foreground(statusTone).Render(status)
}

func panelEdge(half string, width int, tone color.Color) string {
	return " " + lipgloss.NewStyle().Foreground(tone).Render(strings.Repeat(half, width-2)) + " "
}

type shownTile struct {
	protocol.ApiTile
	rows []row
}

func shownTiles(person protocol.ApiPerson, now time.Time) []shownTile {
	var tiles []shownTile
	for _, tile := range person.Tiles {
		if rows := tileRows(tile, now); len(rows) > 0 {
			tiles = append(tiles, shownTile{tile, rows})
		}
	}
	return tiles
}

// Keep in agreement with pack in Gallery.kt: each tile into the first free place.
func packed(tiles []shownTile) []image.Rectangle {
	places := make([]image.Rectangle, 0, len(tiles))
	for _, tile := range tiles {
		cols := min(max(sizeOr(tile.Cols, 2), 1), gridColumns)
		rows := min(max(sizeOr(tile.Rows, 1), 1), maxTileRows)
		for spot := 0; ; spot++ {
			x, y := spot%gridColumns, spot/gridColumns
			place := image.Rect(x, y, x+cols, y+rows)
			if place.Max.X <= gridColumns && !slices.ContainsFunc(places, place.Overlaps) {
				places = append(places, place)
				break
			}
		}
	}
	return places
}

const maxTileRows = 6

func sizeOr(size *int, fallback int) int {
	if size == nil {
		return fallback
	}
	return *size
}

func (s scene) pictured(tiles []shownTile, places []image.Rectangle) (board, bool) {
	if !s.gallery.draws() {
		return board{}, false
	}
	drawn := make([]cardTile, len(tiles))
	for i, tile := range tiles {
		drawn[i] = cardTile{place: places[i], scale: 1}
		if tile.Picture != nil && s.gallery.file(tile.Picture.Path) != nil {
			drawn[i].path = tile.Picture.Path
			if scale, moves := s.arrived[tile.Picture.Path]; moves {
				drawn[i].scale = scale
			}
		} else if !s.waiting {
			return board{}, false
		}
	}
	picture, rows := s.gallery.card(drawn, gridCells)
	blank := lipgloss.NewStyle().Background(s.colors.panel).Render(strings.Repeat(" ", gridCells))
	return board{
		lines:    slices.Repeat([]string{blank}, rows),
		pictures: []tea.Image{{Image: picture, Width: gridCells, Height: rows, Fit: tea.FitStretch}},
	}, true
}

func (s scene) painted(tiles []shownTile, places []image.Rectangle) board {
	rows := 0
	for _, place := range places {
		rows = max(rows, place.Max.Y)
	}
	floor := lipgloss.NewStyle().Background(s.colors.panel).Width(gridCells).Height(rows * pitchRows).Render("")
	layers := []*lipgloss.Layer{lipgloss.NewLayer(floor)}
	for i, tile := range tiles {
		place := places[i]
		block := s.block(tile, place)
		layers = append(layers, lipgloss.NewLayer(block).X(place.Min.X*pitchCells).Y(place.Min.Y*pitchRows).Z(1))
	}
	return board{lines: strings.Split(lipgloss.NewCompositor(layers...).Render(), "\n")}
}

// A tile takes half a row less than its cells, which leaves the gap to the next one as wide as it is high.
func (s scene) block(tile shownTile, place image.Rectangle) string {
	width, height := place.Dx()*pitchCells-1, place.Dy()*pitchRows-1
	if photo := s.photo(tile, width, height); photo != "" {
		return photo
	}
	tone := s.tone(tile, place)
	words, quiet := s.colors.inksOn(tone)
	if isSet(tile.Stale) {
		words = quiet
	}
	face := lipgloss.NewStyle().Background(tone)
	lines := tileText(tile.rows, width-2, height-1, face.Foreground(words), face.Foreground(quiet))
	inside := face.Width(width).Height(height-1).Padding(0, 1).Render(strings.Join(lines, "\n"))
	corner := lipgloss.NewStyle().Foreground(tone).Background(s.colors.panel)
	middle := face.Render(strings.Repeat(" ", width-2))
	bottom := corner.Render(" " + strings.Repeat("▀", width-2) + " ")
	return corner.Render("▄") + middle + corner.Render("▄") + "\n" + inside + "\n" + bottom
}

func tileText(rows []row, width, height int, main, quiet lipgloss.Style) []string {
	line := func(style lipgloss.Style, text string) string { return style.Render(cut(text, width)) }
	if len(rows) > 1 && len(rows)*2 > height {
		var lines []string
		for _, entry := range rows[:min(len(rows), height)] {
			label, text := fit(entry.label, " "+entry.text, width)
			lines = append(lines, quiet.Render(label)+main.Bold(true).Render(text))
		}
		return lines
	}
	var lines []string
	for i, entry := range rows {
		extra := entry.extra(width, main, quiet)
		rest := (len(rows) - i - 1) * 2
		if !entry.media {
			lines = append(lines, line(quiet, entry.label))
		}
		free := max(height-len(lines)-rest-len(extra), 1)
		wrapped := strings.Split(ansi.Wrap(entry.text, width, ""), "\n")
		if len(wrapped) > free {
			wrapped = append(wrapped[:free-1:free-1], strings.Join(wrapped[free-1:], " "))
		}
		for _, part := range wrapped {
			lines = append(lines, line(main.Bold(true), part))
		}
		left := max(height-len(lines)-rest, 0)
		lines = append(lines, extra[max(len(extra)-left, 0):]...)
	}
	return lines
}

func (r row) extra(width int, main, quiet lipgloss.Style) []string {
	var lines []string
	if r.detail != "" {
		lines = append(lines, quiet.Render(cut(r.detail, width)))
	}
	fill := r.fill
	if r.track != nil {
		played := float64(r.track.position) / float64(r.track.length)
		fill = &played
	}
	if fill != nil {
		done := int(min(max(*fill, 0), 1)*float64(width) + 0.5)
		lines = append(lines, main.Render(strings.Repeat("━", done))+quiet.Render(strings.Repeat("─", width-done)))
	}
	return lines
}

func (s scene) tone(tile shownTile, place image.Rectangle) color.Color {
	if isSet(tile.Stale) {
		return s.colors.raised
	}
	switch tile.Type {
	case "media", "text", "scene":
		return s.colors.raised
	case "game":
		return gameTone
	case "weather", "air":
		return skyTone
	}
	return s.colors.tiles[(place.Min.X+place.Min.Y)%len(s.colors.tiles)]
}

func (p palette) inksOn(tone color.Color) (words, quiet color.Color) {
	words = p.text
	if bright(tone) {
		words = ink
	} else if tone != p.raised {
		words = snow
	}
	return words, lipgloss.Blend1D(10, words, tone)[quietStep]
}

func bright(tone color.Color) bool {
	r, g, b, _ := tone.RGBA()
	return (0.299*float64(r)+0.587*float64(g)+0.114*float64(b))/0xffff > brightTone
}

func (s scene) photo(tile shownTile, width, height int) string {
	path := newestPhoto(tile.ApiTile)
	if path == "" || s.gallery == nil {
		return ""
	}
	size := image.Pt(width*blockPixels, height*blockPixels+1)
	photo := s.gallery.keep(fmt.Sprintf("%s cropped %v", path, size), func() image.Image {
		whole := s.gallery.file(path)
		if whole == nil {
			return nil
		}
		small := image.NewNRGBA(image.Rectangle{Max: size})
		draw.CatmullRom.Scale(small, small.Rect, whole, middleOf(whole.Bounds(), width, height*2+1), draw.Src, nil)
		s.cutCorners(small)
		return small
	})
	if photo == nil {
		return ""
	}
	blocks := mosaic.New().Width(width).Height(height).Scale(blockPixels).Symbol(mosaic.Quarter)
	upper := photo.(*image.NRGBA).SubImage(image.Rect(0, 0, size.X, size.Y-1))
	return blocks.Render(upper) + s.lastHalfRow(photo, width)
}

func (s scene) cutCorners(photo *image.NRGBA) {
	panel := image.NewUniform(s.colors.panel)
	for _, y := range []int{0, photo.Rect.Max.Y - 1} {
		for _, x := range []int{0, photo.Rect.Max.X - blockPixels} {
			draw.Draw(photo, image.Rect(x, y, x+blockPixels, y+1), panel, image.Point{}, draw.Src)
		}
	}
}

func (s scene) lastHalfRow(photo image.Image, width int) string {
	var row strings.Builder
	face := lipgloss.NewStyle().Background(s.colors.panel)
	for x := range width {
		row.WriteString(face.Foreground(photo.At(x*blockPixels, photo.Bounds().Max.Y-1)).Render("▀"))
	}
	return row.String()
}

func newestPhoto(tile protocol.ApiTile) string {
	if tile.Type != "photos" || len(tile.Items) == 0 {
		return ""
	}
	newest := slices.MaxFunc(tile.Items, func(a, b protocol.ApiItem) int { return postedAt(a).Compare(postedAt(b)) })
	return str(newest.Path)
}

func postedAt(post protocol.ApiItem) time.Time {
	if post.PostedAt == nil {
		return time.Time{}
	}
	return *post.PostedAt
}

func middleOf(whole image.Rectangle, width, height int) image.Rectangle {
	w, h := whole.Dx(), whole.Dy()
	if w*height > h*width {
		w = max(h*width/height, 1)
	} else {
		h = max(w*height/width, 1)
	}
	corner := image.Pt(whole.Min.X+(whole.Dx()-w)/2, whole.Min.Y+(whole.Dy()-h)/2)
	return image.Rectangle{Min: corner, Max: corner.Add(image.Pt(w, h))}
}
