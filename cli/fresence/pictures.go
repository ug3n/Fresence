//go:build linux

package main

import (
	"crypto/rand"
	"errors"
	"fmt"
	"image"
	"image/color"
	"io"
	"math"
	"os"
	"strings"

	tea "charm.land/bubbletea/v2"
	"charm.land/lipgloss/v2"
	"github.com/charmbracelet/x/ansi"
	"github.com/charmbracelet/x/ansi/kitty"
	"golang.org/x/image/draw"

	_ "image/jpeg"
	_ "image/png"

	_ "golang.org/x/image/webp"
)

const (
	cardDp        = 328.0
	tileGapDp     = 8.0
	tileCornerDp  = 16.0
	maxPhotoSide  = 1 << 13
	kittyPalette  = 255
	antialiasEdge = 0.5
)

type probe struct{ support tea.ImageSupportMsg }

func (p *probe) Init() tea.Cmd  { return tea.RequestImageSupport }
func (p *probe) View() tea.View { return tea.NewView("") }
func (p *probe) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	if support, ok := msg.(tea.ImageSupportMsg); ok {
		p.support = support
		return p, tea.Quit
	}
	return p, nil
}

func askPictureSupport(options []tea.ProgramOption) tea.ImageSupportMsg {
	asked := &probe{support: tea.ImageSupportMsg{Protocol: tea.ImageProtocolHalfBlocks}}
	if _, err := tea.NewProgram(asked, options...).Run(); err != nil {
		return tea.ImageSupportMsg{Protocol: tea.ImageProtocolHalfBlocks}
	}
	return asked.support
}

type gallery struct {
	support tea.ImageSupportMsg
	colors  palette
	kept    map[string]image.Image
	used    map[string]image.Image
}

func newGallery(support tea.ImageSupportMsg, colors palette) *gallery {
	return &gallery{support: support, colors: colors, kept: map[string]image.Image{}, used: map[string]image.Image{}}
}

func (g *gallery) draws() bool {
	return g != nil && g.support.Protocol != tea.ImageProtocolHalfBlocks && g.support.Protocol != tea.ImageProtocolAuto
}

// A picture no frame asked for since the last turn is dropped.
func (g *gallery) turn() {
	if g != nil {
		g.kept, g.used = g.used, map[string]image.Image{}
	}
}

func (g *gallery) keep(key string, build func() image.Image) image.Image {
	made, ok := g.used[key]
	if !ok {
		made, ok = g.kept[key]
	}
	if !ok {
		made = build()
	}
	if made != nil {
		g.used[key] = made
	}
	return made
}

func (g *gallery) file(path string) image.Image {
	return g.keep(path, func() image.Image {
		picture, err := readPicture(path)
		if err != nil {
			return nil
		}
		return picture
	})
}

func (g *gallery) scaled(path string, size image.Point) image.Image {
	return g.keep(fmt.Sprintf("%s %v", path, size), func() image.Image {
		picture := g.file(path)
		if picture == nil {
			return nil
		}
		small := image.NewNRGBA(image.Rectangle{Max: size})
		draw.CatmullRom.Scale(small, small.Rect, picture, picture.Bounds(), draw.Src, nil)
		return small
	})
}

func readPicture(path string) (image.Image, error) {
	file, err := os.Open(path) //nolint:gosec // the path is from the user's own app
	if err != nil {
		return nil, err
	}
	defer file.Close()
	size, _, err := image.DecodeConfig(file)
	if err != nil {
		return nil, err
	}
	if size.Width > maxPhotoSide || size.Height > maxPhotoSide {
		return nil, errors.New("the picture is too large")
	}
	if _, err := file.Seek(0, io.SeekStart); err != nil {
		return nil, err
	}
	picture, _, err := image.Decode(file)
	return picture, err
}

type cardTile struct {
	place image.Rectangle
	path  string
	scale float64
}

// The tiles of a card with the gaps and corners the app draws, for a box `cols` cells wide.
func (g *gallery) card(tiles []cardTile, cols int) (image.Image, int) {
	width := cols * g.support.CellWidth
	rows := 0
	key := fmt.Sprint(width)
	for _, tile := range tiles {
		rows = max(rows, tile.place.Max.Y)
		key += fmt.Sprintf("|%v %s %.3f", tile.place, tile.path, tile.scale)
	}
	dp := float64(width) / cardDp
	gap := tileGapDp * dp
	pitch := (float64(width) + gap) / gridColumns
	at := func(cells int) int { return int(math.Round(float64(cells) * pitch)) }
	height := at(rows) - int(math.Round(gap))
	cellRows := (height + g.support.CellHeight - 1) / g.support.CellHeight
	return g.keep(key, func() image.Image {
		card := image.NewNRGBA(image.Rect(0, 0, width, cellRows*g.support.CellHeight))
		draw.Draw(card, card.Rect, image.NewUniform(g.colors.panel), image.Point{}, draw.Src)
		for _, tile := range tiles {
			box := image.Rect(at(tile.place.Min.X), at(tile.place.Min.Y),
				at(tile.place.Max.X)-int(math.Round(gap)), at(tile.place.Max.Y)-int(math.Round(gap)))
			picture := image.Image(nil)
			if tile.path != "" {
				picture = g.scaled(tile.path, box.Size())
			}
			if picture == nil {
				fillRounded(card, box, tileCornerDp*dp, g.colors.raised)
				continue
			}
			grown := scaledBox(box, tile.scale)
			draw.ApproxBiLinear.Scale(card, grown, picture, picture.Bounds(), draw.Over, nil)
		}
		return card
	}), cellRows
}

func scaledBox(box image.Rectangle, scale float64) image.Rectangle {
	dx := int(float64(box.Dx()) * (1 - scale) / 2)
	dy := int(float64(box.Dy()) * (1 - scale) / 2)
	return image.Rect(box.Min.X+dx, box.Min.Y+dy, box.Max.X-dx, box.Max.Y-dy)
}

// The one row of cells above or below a card, where the panel ends in round corners.
func (g *gallery) edge(cols int, top bool) image.Image {
	return g.keep(fmt.Sprint("edge ", cols, top), func() image.Image {
		width, height := cols*g.support.CellWidth, g.support.CellHeight
		strip := image.NewNRGBA(image.Rect(0, 0, width, height))
		radius := float64(height) * 3 / 4
		panel := image.Rect(0, height/4, width, 3*height)
		if !top {
			panel = image.Rect(0, -2*height, width, height-height/4)
		}
		fillRounded(strip, panel, radius, g.colors.panel)
		return strip
	})
}

func fillRounded(into *image.NRGBA, box image.Rectangle, radius float64, tone color.Color) {
	middle := [2]float64{float64(box.Min.X+box.Max.X) / 2, float64(box.Min.Y+box.Max.Y) / 2}
	half := [2]float64{float64(box.Dx())/2 - radius, float64(box.Dy())/2 - radius}
	solid := color.NRGBAModel.Convert(tone).(color.NRGBA) //nolint:forcetypeassert // the model returns NRGBA
	visible := box.Intersect(into.Rect)
	for y := visible.Min.Y; y < visible.Max.Y; y++ {
		for x := visible.Min.X; x < visible.Max.X; x++ {
			dx := max(math.Abs(float64(x)+0.5-middle[0])-half[0], 0)
			dy := max(math.Abs(float64(y)+0.5-middle[1])-half[1], 0)
			cover := min(max(radius-math.Hypot(dx, dy)+antialiasEdge, 0), 1)
			if cover > 0 {
				solid.A = uint8(math.Round(cover * math.MaxUint8))
				into.SetNRGBA(x, y, solid)
			}
		}
	}
}

// Bubble Tea takes its pictures off the screen when it quits, so a reply that stays in the scrollback places them itself.
func placeForGood(out io.Writer, lines []string, pictures []tea.Image, wrap func(string) string) (string, error) {
	layers := []*lipgloss.Layer{lipgloss.NewLayer(strings.Join(lines, "\n"))}
	ids := map[image.Image]int{}
	base, err := randomByte()
	if err != nil {
		return "", err
	}
	for _, picture := range pictures {
		id, sent := ids[picture.Image]
		if !sent {
			next := len(ids)
			id = (int(base)+next/kittyPalette)%kittyPalette + 1
			id = id<<24 | (next%kittyPalette + 1)
			ids[picture.Image] = id
			if err := kitty.EncodeGraphics(out, picture.Image, &kitty.Options{
				Action: kitty.TransmitAndPut, ID: id, Quiet: 2, Format: kitty.PNG, Transmission: kitty.Direct,
				VirtualPlacement: true, Columns: picture.Width, Rows: picture.Height, Chunk: true, ChunkFormatter: wrap,
			}); err != nil {
				return "", err
			}
		}
		layers = append(layers, lipgloss.NewLayer(placeholders(id, picture)).X(picture.X).Y(picture.Y).Z(1))
	}
	return lipgloss.NewCompositor(layers...).Render(), nil
}

func placeholders(id int, picture tea.Image) string {
	style := ansi.Style{}.ForegroundColor(ansi.IndexedColor(id & 0xff)) //nolint:gosec // one byte
	rows := make([]string, picture.Height)
	for y := range rows {
		var row strings.Builder
		for x := range picture.Width {
			row.WriteRune(kitty.Placeholder)
			row.WriteRune(kitty.Diacritic(y))
			row.WriteRune(kitty.Diacritic(x))
			row.WriteRune(kitty.Diacritic(id >> 24))
		}
		rows[y] = style.Styled(row.String())
	}
	return strings.Join(rows, "\n")
}

func randomByte() (byte, error) {
	var one [1]byte
	_, err := rand.Read(one[:])
	return one[0], err
}
