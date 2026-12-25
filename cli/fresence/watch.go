//go:build linux

package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"image"
	"math"
	"os"
	"os/signal"
	"slices"
	"strings"
	"time"

	"charm.land/bubbles/v2/viewport"
	tea "charm.land/bubbletea/v2"
	"github.com/charmbracelet/harmonica"
	"github.com/charmbracelet/x/ansi"
	"golang.org/x/sys/unix"

	protocol "github.com/ug3n/Fresence/protocol/go"
)

const (
	picturesWithin = 2 * time.Second
	picturesSettle = 600 * time.Millisecond
	askAgainAfter  = 200 * time.Millisecond
	newsLasts      = 2500 * time.Millisecond
	framesPerSec   = 30
	arrivalHz      = 2.6
	arrivalDamping = 0.55
)

type (
	roomsMsg  []protocol.ApiRoom
	secondMsg time.Time
	frameMsg  time.Time
	endedMsg  struct{ err error }
)

type arrival struct {
	person, path    string
	at              time.Time
	scale, velocity float64
}

type watching struct {
	screen     *terminal
	view       viewport.Model
	scene      scene
	rooms      []protocol.ApiRoom
	board      board
	started    time.Time
	height     int
	posts      map[string]bool
	drawnPhoto map[string]string
	arrivals   []arrival
	spring     harmonica.Spring
	animating  bool
	err        error
}

func newWatching(screen *terminal, rooms []protocol.ApiRoom, support tea.ImageSupportMsg) *watching {
	colors, now := screen.colors(), screen.now()
	w := &watching{
		screen:  screen,
		view:    viewport.New(),
		scene:   scene{colors: colors, blocks: screen.blocks, gallery: newGallery(support, colors)},
		started: now,
		spring:  harmonica.NewSpring(harmonica.FPS(framesPerSec), 2*math.Pi*arrivalHz, arrivalDamping),
	}
	w.scene.width, w.height = screen.size()
	w.take(rooms)
	w.layout()
	return w
}

func (w *watching) Init() tea.Cmd { return nextSecond() }

func nextSecond() tea.Cmd {
	return tea.Every(time.Second, func(t time.Time) tea.Msg { return secondMsg(t) })
}

func nextFrame() tea.Cmd {
	return tea.Tick(time.Second/framesPerSec, func(t time.Time) tea.Msg { return frameMsg(t) })
}

func (w *watching) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	var next tea.Cmd
	switch msg := msg.(type) {
	case roomsMsg:
		w.take(msg)
		if len(w.arrivals) > 0 && !w.animating {
			w.animating = true
			next = nextFrame()
		}
	case frameMsg:
		w.animating = w.step()
		if w.animating {
			next = nextFrame()
		}
	case secondMsg:
		next = nextSecond()
	case tea.WindowSizeMsg:
		w.scene.width, w.height = msg.Width, msg.Height
	case tea.ImageSupportMsg:
		w.scene.gallery = newGallery(msg, w.scene.colors)
	case tea.KeyPressMsg:
		switch msg.String() {
		case "q", "ctrl+c":
			return w, tea.Quit
		case "g", "home":
			w.view.GotoTop()
		case "G", "end":
			w.view.GotoBottom()
		default:
			w.view, next = w.view.Update(msg)
		}
		return w, next
	case endedMsg:
		w.err = msg.err
		return w, tea.Quit
	default:
		return w, nil
	}
	w.layout()
	return w, next
}

func (w *watching) layout() {
	w.scene.now = w.screen.now()
	w.scene.waiting = w.scene.now.Sub(w.started) < picturesWithin
	w.scene.arrived = map[string]float64{}
	for _, a := range w.arrivals {
		w.scene.arrived[a.person], w.scene.arrived[a.path] = 1, a.scale
	}
	w.scene.gallery.turn()
	w.board = w.scene.board(w.rooms)
	w.view.SetWidth(w.scene.width)
	page := w.height
	if len(w.board.lines) > w.height {
		page = max(w.height-1, 1)
	}
	w.view.SetHeight(page)
	w.view.SetContentLines(w.board.lines)
	w.view.SetYOffset(w.view.YOffset())
}

func (w *watching) View() tea.View {
	content, total, top := w.view.View(), len(w.board.lines), w.view.YOffset()
	page := w.view.Height()
	if total > page && w.height > 1 {
		place := fmt.Sprintf("%d-%d of %d", top+1, min(top+page, total), total)
		content += "\n" + cut(w.scene.colors.quiet().Render(place), w.scene.width)
	}
	shown := tea.NewView(content)
	shown.AltScreen = true
	window := image.Rect(0, 0, w.scene.width, page)
	for _, picture := range w.board.pictures {
		picture.Y -= top
		picture.Clip = &window
		shown.Images = append(shown.Images, picture)
	}
	return shown
}

// A photo arrives once the app has drawn its tile again: the state with the post itself still carries the old picture.
func (w *watching) take(rooms []protocol.ApiRoom) {
	w.rooms = rooms
	now := w.screen.now()
	posts, drawn := map[string]bool{}, map[string]string{}
	for _, room := range rooms {
		for _, person := range room.People {
			for i, tile := range person.Tiles {
				newest := newestPhoto(tile)
				if newest == "" {
					continue
				}
				key := fmt.Sprintf("%s/%s/%s", room.ID, person.ID, orElse(tile.ID, fmt.Sprint(i)))
				path := ""
				if tile.Picture != nil {
					path = tile.Picture.Path
				}
				fresh := w.posts != nil && !w.posts[newest]
				undrawn := fresh && w.scene.gallery.draws() && path == w.drawnPhoto[key]
				if fresh && !undrawn && !w.arriving(person.ID) {
					w.arrivals = append(w.arrivals, arrival{person: person.ID, path: path, at: now})
				}
				drawn[key] = path
				for _, post := range tile.Items {
					if shown := str(post.Path); !undrawn || w.posts[shown] {
						posts[shown] = true
					}
				}
			}
		}
	}
	w.posts, w.drawnPhoto = posts, drawn
}

func (w *watching) arriving(person string) bool {
	for _, a := range w.arrivals {
		if a.person == person {
			return true
		}
	}
	return false
}

func (w *watching) step() (moving bool) {
	now := w.screen.now()
	left := w.arrivals[:0]
	for _, a := range w.arrivals {
		if now.Sub(a.at) < newsLasts {
			a.scale, a.velocity = w.spring.Update(a.scale, a.velocity, 1)
			left = append(left, a)
		}
	}
	w.arrivals = left
	return len(left) > 0
}

func watchScreen(runtimeDir string, read *protocol.ApiRead, out output) error {
	support := out.term.pictures()
	if newGallery(support, palette{}).draws() {
		read.Pictures = new(true)
	}
	states := make(chan []protocol.ApiRoom)
	ended := make(chan error, 1)
	left := make(chan struct{})
	defer close(left)
	go func() {
		ended <- guarded(func() error {
			return stream(runtimeDir, protocol.ApiRequest{Watch: read}, func(ok json.RawMessage) error {
				result, err := decodePrintable(ok)
				if err != nil {
					return err
				}
				select {
				case states <- result.Rooms:
				case <-left:
				}
				return nil
			})
		})
	}()

	var model *watching
	select {
	case rooms := <-states:
		model = newWatching(out.term, rooms, support)
	case err := <-ended:
		return err
	}

	options := out.term.program
	if model.scene.gallery.draws() {
		options = append(slices.Clip(options), tea.WithFilter(unsynchronized))
	}
	program := tea.NewProgram(model, options...)
	hangup := make(chan os.Signal, 1)
	signal.Notify(hangup, unix.SIGHUP)
	defer signal.Stop(hangup)
	go func() {
		for {
			select {
			case rooms := <-states:
				program.Send(roomsMsg(rooms))
			case err := <-ended:
				program.Send(endedMsg{err})
				return
			case <-hangup:
				program.Quit()
			case <-left:
				return
			}
		}
	}()
	if _, err := program.Run(); err != nil && !errors.Is(err, tea.ErrInterrupted) {
		return err
	}
	return model.err
}

// kitty 0.51 drops every picture from a frame it paints in the middle of a synchronized update.
func unsynchronized(_ tea.Model, msg tea.Msg) tea.Msg {
	if report, ok := msg.(tea.ModeReportMsg); ok && report.Mode == ansi.ModeSynchronizedOutput {
		return nil
	}
	return msg
}

func getScreen(runtimeDir string, read *protocol.ApiRead, out output) error {
	support := out.term.pictures()
	stays := support.Protocol == tea.ImageProtocolKitty
	if !stays {
		support.Protocol = tea.ImageProtocolHalfBlocks
	} else {
		read.Pictures = new(true)
	}
	var rooms []protocol.ApiRoom
	started := time.Now()
	for steady, before := started, 0; ; time.Sleep(askAgainAfter) {
		err := exchange(runtimeDir, protocol.ApiRequest{Get: read}, func(ok json.RawMessage) error {
			result, err := decodePrintable(ok)
			rooms = result.Rooms
			return err
		})
		if err != nil {
			return err
		}
		drawn, lacking := countPictures(rooms)
		if drawn != before {
			steady, before = time.Now(), drawn
		}
		settled := drawn > 0 && time.Since(steady) > picturesSettle
		if !stays || lacking == 0 || settled || time.Since(started) > picturesWithin {
			break
		}
	}
	colors := out.term.colors()
	width, _ := out.term.size()
	drawn := scene{
		colors: colors, now: out.term.now(), width: width, blocks: out.term.blocks, gallery: newGallery(support, colors),
	}.board(rooms)
	text := strings.Join(drawn.lines, "\n")
	if len(drawn.pictures) > 0 {
		wrap := func(sequence string) string { return sequence }
		if os.Getenv("TMUX") != "" {
			wrap = ansi.TmuxPassthrough
		}
		var err error
		if text, err = placeForGood(out, drawn.lines, drawn.pictures, wrap); err != nil {
			return err
		}
	}
	_, err := fmt.Fprintln(out, text)
	return err
}

func countPictures(rooms []protocol.ApiRoom) (drawn, lacking int) {
	for _, room := range rooms {
		for _, person := range room.People {
			for _, tile := range person.Tiles {
				if tile.Picture == nil {
					lacking++
				} else {
					drawn++
				}
			}
		}
	}
	return drawn, lacking
}
