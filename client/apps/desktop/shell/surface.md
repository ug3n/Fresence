# Add a surface

For an agent drawing Fresence tiles in a place this module has no painter for. A Quickshell or other QML shell
has one already: follow [guide.md](guide.md). Its "Rules" apply here too: before the first edit name the files and
how the tiles to show are picked, and wait for the answer.

`<module>` is the directory of this file, `lib/app/resources/shell` of the installed app. It holds:

- `scene.mjs` with `hues.mjs`, `outlines.mjs`, `shapes.mjs`, `fonts.mjs`: the player, ES modules;
- `goo.frag`: the shader of `goo` nodes, `goo.frag.qsb` is its build for Qt;
- `fonts/`: the four TTF files;
- `samples/`: invented cards;
- `protocol/scene.md` and `protocol/json/schema/local_api.json`: what a scene means and its fields. In the
  repository: [scene.md](../../../../protocol/scene.md). Read it first;
- `link.mjs`: the rules of the connection, an ES module without a toolkit, see "Connection";
- `FresenceScene.qml`, `FresenceTile.qml`: the reference surface, to read, not to import;
- `../fresence`, the command line program. `fresence` below is this file: one from `PATH` may be another version.

## Choose a level

| Level | Gets | For |
|---|---|---|
| data | the fields of `fresence get --json` | bars, scripts, anything that shows values |
| scene | custom, battery and music tiles with motion and taps | own tiles |

A surface may mix them: tiles without a `scene` are drawn from their fields, see "Cards" in the guide. At scale 1 a
tile is `cols * 80 - 8` by `rows * 80 - 8` px, one unit of its scene a pixel.

A surface that can only show images adds `--pictures` to `watch`; a tile then has `picture`, `{path, width, height}` of a
PNG at rest, once it is drawn. `get` carries only what is drawn already, so the first one may have none.

Scenes and pictures mix as well: with `--scenes --pictures` draw the `scene` of a tile that has one and the `picture` of
the others. A picture is made for a tile of `cols * 84 - 8` by `rows * 84 - 8`, 3 px to a unit, with corners of 16 in
it: scale it to the size of your tile and give the scenes corners of 16 too, their own are 22.

## Connection

`fresence watch --json --scenes` prints one line `{"rooms": [...]}` per state, the whole state each time; add
`--pictures` for the pictures. Build on the samples first: `samples/rooms.json` has the same shape, and needs no app.
A relative `path` of a photo there is beside the file.

When the process ends, start it again, after 1 s, 2 s, 4 s, then every 5 s.

| End | Meaning | Show |
|---|---|---|
| exit 3, stderr `the local API is off` | switched off | nothing of the cards |
| exit 3, anything else | the app is not running | the last state, dimmed and still, for up to 10 minutes |
| exit 1, stderr with `bad_request` | the app is older than the module | ask to update the app |

A starting app may answer "off" for up to 30 s: keep the closed state that long. A tile is picked by the ids of
room, person and tile, from `catalog(rooms)`; one that is absent is not shown now, and keeps its place.

A tile is at 0.45 opacity while the app is closed or the tile is `stale`, reached over 200 ms, out-quad. An empty
place is `notice(kind)` centred on a `surface` plate with an `outlineVariant` border, in `onSurfaceVariant`, at the
size the tile had. Its text is 13 px, 8 px from the edges, wrapped between words, shrunk to 11 px where it does not fit
and then elided. While the app is closed the place shows the `icon` of the tile instead, 32 px in `onSecondaryContainer`
on the outline `figureOf(tile)`, 60 px in `secondaryContainer`, 9 px above the centre, over the notice at 11 px, 12 px from
the bottom; a tile lower than 100 px has the icon alone, 20 px on 36, in the centre. A scene that is not readable shows its `label`, one elided line, over `notice("newer")`.

`link.mjs` holds these rules, keep the state in your surface and pass it through. `now` is `Date.now()`:

| Function | Gives |
|---|---|
| `initial()` | the state before the first line: `status` `connecting`, `rooms` null |
| `received(rooms)` | the state of a line |
| `reasonOf(code, stderr)` | why the process ended: `closed`, `off` or `old` |
| `lost(state, reason, now)` | the state after that end |
| `switched(state, before, after)` | the state when the sample file changes, `""` is live |
| `sampled(state, file, path, now)` | the state of a sample `file` read at `path`, a status alone included |
| `view(state, room, person, tile)` | `{kind, scene, own, dimmed, closed}` of one tile. `kind` `scene` comes with `label`; `picture`, a tile with no scene and a `picture`, with `path`; another `kind` is `hidden` or the `status`. A tile on the card with no scene has `cols` and `rows`, and `pending` while the app is on and no picture has come |
| `iconOf(tile)`, `figureOf(id)` | the Material Symbol of a tile and the name of the outline behind it, for `outlinePoints` of `outlines.mjs`. Keep the icon with the size: a closed app cannot say it |
| `notice(kind)` | the words of an empty place for that `kind`, `""` for `connecting`; `newer` asks to reload |
| `catalog(rooms)` | the tiles that have an id: `{id, room, person, tile, name, personName, type, icon, cols, rows}` |
| `chosenFrom(text)`, `choose(chosen, entry)`, `unchoose(chosen, id)` | a choice kept as JSON `{"tiles": chosen}`, in a file of your own |
| `actArguments(room, tile, tap)` | the arguments of `fresence` for a tap |

## The painter

Needs: ES modules (Node, a web view, GJS), SVG path data (`M L C Q Z`, `A`), fill and stroke, linear and radial
gradients, clipping by a path, images, text in a given font. The paths of the player are absolute `M L C Q Z`,
and `A` for the round ends of a tapering line.

Functions of `scene.mjs`. `side` is `sideOf(scene, turned)`, `unit` is pixels per scene unit, `scene` and `side` are
the objects from JSON.

| Function | Gives |
|---|---|
| `readable(scene)` | false for a newer scene |
| `createPlayer()` | a player, one per tile |
| `player.paint(palette, dark, style)` | colours, see "The module" in the guide; `paint(null, dark)` for the app's own. Call before `show`, and `show` again after a change |
| `sideOf(scene, turned)` | the side to draw |
| `player.show(side, wallMs, animate)` | takes the scene; false when unreadable |
| `picturesOf(side)` | files to load |
| `player.hang(loaded, animate)` | `loaded` maps a file to true or false (failed); one still loading is absent |
| `player.step(dt, awake, wallMs)` | one frame, `dt` in seconds |
| `player.due(awake)` | ms to the next frame: 0 is the next frame, null is never |
| `player.loops()` | the tile has loops |
| `player.lives(awake)` | loops run or are still easing to a stop |
| `player.time.wallMs` | the time texts and spans are read at; settable |
| `player.width()`, `player.height()` | tile size in scene units, moving |
| `player.plateColor()` | plate colour |
| `player.roots` | top nodes, drawn in order |
| `viewData(player, node, unit, reach, measure)` | what to draw for a node; the same object as before when nothing in it changed, so skip that node, and never write to it |
| `tapTargets(side, wallMs)` | nodes that take a tap |
| `targetAt(scene, targets, x, y, width, height, least)` | the target under a point of the plate, or null; sizes in px, `least` 48 |
| `present(player, scene, turned, palette, dark, style, now, animate)` | `paint` and `show` of the side that faces the user; `{files, targets, appeared}`: to load, to aim at, and whether the tile drew nothing before |
| `aim(scene, targets, x, y, width, height)` | a press at a point of the plate, sizes in px: `{hit, dip}`, `hit` null for the whole tile; null when nothing takes a tap there |
| `tapAction(scene, aimed)` | what a finished press does: `{kind}` is `send` with its `tap`, `turn` or `none` |
| `schedule(player, seen, awake)` | `{wait, forget}`: ms to the next frame or null, and whether to drop the time of the last one |
| `dtOf(now, last)` | `dt` of a frame in seconds from two times in ms; `last` 0 for the first |
| `hexOf(colour)`, `paletteOf(palette, dark, style).roles` | a role as a string |

`viewData` returns, in pixels:

| Field | Draw |
|---|---|
| `x`, `y`, `scale`, `rotation`, `opacity` | translate, then scale and rotate (degrees) about that point; opacity covers the children; skip at 0 |
| `clip`, `out` | path to cut to, or null; `out` keeps the outside. An empty path has no inside |
| `picture` | `{width, height, saturation, layers: [{file, alpha}]}` centred on the point, each image cover-cropped |
| `shapes` | in order `{d, fill, stroke, width, gradient}`; fill by the nonzero rule; stroke with round caps and joins when `width` is above 0; a `gradient` `{radial, radius, x1, y1, x2, y2, from, to}` replaces `fill` |
| `runs` | `{text, font, x, y, size, width, alpha}`: left end and baseline, in the colour `ink`; squeeze a run wider than `width` |
| `children` | nodes, call `viewData` on each |

Tracing a `goo` node costs most of a core while it moves. With a sixth argument `true` one of up to 16 blobs comes with
no `shapes` and with `goo`, the uniforms of `goo.frag` in scene units: draw it with that shader over the box
`goo.width` by `goo.height` whose corner is at `-goo.pad`, three numbers of `blobs` to a blob. Other nodes have `goo` null.

Colours, `ink`, `from` and `to` included, are `#aarrggbb` or `transparent`: convert for your toolkit. Any field of a
shape but `d` may be absent. Pass `ceil(max(player.width(), player.height()) * unit)` as `reach`; in the result
`reach`, `clipKind` and a shape's `kind` and `frame` serve Qt's renderer only.

Fonts by `font` of a run:

| `font`, without a `-tabular` ending | File in `fonts/` | Variation axes |
|---|---|---|
| `icon` | `material_symbols_rounded.ttf`, the text is a ligature name | none |
| `mono` | `google_sans_code.ttf` | `wght` |
| ends with `-cyrillic` | `google_sans.ttf` | `wght` |
| other | `google_sans_flex.ttf` | `wdth`, `wght`, `ROND` |

A `font` ending with `-tabular` holds a running time: set tabular figures for it and for no other.
`FACES[face]` of `scene.mjs` (drop `-cyrillic`) is `[wdth, wght, ROND]`; a file with `wght` alone takes the second.
Set no hinting. A toolkit that cannot turn hinting off can fill the glyph outlines at 100 px and
scale them; colour glyphs (emoji) are then drawn as text. The player lays text out by the widths of these fonts. With
a font of your own pass `measure(font, text)`, its width per unit of size, and wider texts are drawn smaller; else
pass `null`.

## The clock

Keep per tile the last scene taken, `turned`, `stale`, and the time of the last step.

- A new scene, seen: `present(player, scene, turned, palette, dark, style, Date.now(), true)`, load `files`, `hang`,
  draw, schedule. Skip a scene equal to the last one. A new palette or style goes the same way.
- A new scene, hidden: mark `stale`; present it with `animate` false when seen again. A tile never shown takes its
  first scene with `animate` false.
- A picture loaded or failed: `hang(loaded, seen)`, draw, schedule.
- Schedule, also when `awake` or "seen" changes: `schedule(player, seen, awake)`. A null `wait` stops the timer, 0 is
  the next frame. With `forget` drop `last`.
- A frame: `step(dtOf(now, last), awake && player.loops(), now)`, draw, schedule.
- Seen again with nothing stale: set `player.time.wallMs` to now, draw, schedule.

## Wire "seen" and "awake"

Seen means the window is on screen, not covered and the screen not locked. Find how the place says so. Where the
toolkit reports nothing, take a tile as unseen when a frame it asked for does not come within 1 s, and as seen when
it comes; a compositor may tell it over IPC (sway: `visible` of the window in `swaymsg -t get_tree`). A hidden tile
draws nothing and turns back to its front.

In calm motion one tile of the surface is awake, for 15 s. A tile takes that claim when it appears (`appeared`
of `present`), is uncovered or is tapped, after it is presented and only when `player.loops()` and the app is not
closed; schedule the tile that lost it again. New data plays its change and leaves the claim alone, or a tile with
data every few seconds would never rest. With motion "always", which the user chooses, every seen tile is awake. While the app is
closed none is: loops stop, ticking texts and spans go on.

## Taps

What a tap does is in [`scene.md`](../../../../protocol/scene.md), "Taps".

- On press `aim`, on release `tapAction`, however long it was held. `scene` in both is the whole scene, `targets`
  those of the side shown.
- A press sinks by `dip`: scale `1 - dip`, 100 ms down and 100 ms back on release, out-quad. With `hit` the node of
  that id sinks about its `pivot`, given in the coordinates of its parent, as its `x` and `y`; else all nodes sink
  about the middle of the tile, and the plate stays.
- `turn`: flip `turned` and present with `animate` true. After 6 s with no touch it turns back; a press stops that
  timer and its release starts it again. Hidden, or with a new scene that has no `back`, it is on its front.
- `send`, on a tile of `me` only: run `fresence` with `actArguments(room, tile, tap)` as a list of arguments, never
  through a shell. One process at a time, later taps wait in order. Exit 0 is done, and output on stdout says another
  device draws the tile. Exit 1 refused this tap. Any other exit, or a lost connection, drops the waiting taps too.
  With `status` not `on` a tap fails at once.
- A tap that failed or was dropped moves the tile sideways: to -5 px in 50 ms, 4 in 80, -2 in 70, 0 in 60.
- A sample sends nothing.

## Check

With `samples/rooms.json`, then `samples/closed.json` (a status alone: the cards stay and dim). Read the sample file
again when it changes, and keep the cards between two sample files with `switched` and `sampled`; to close a running
surface, write `{"status": "closed"}` over a copy of `rooms.json` in use, beside copies of the photos. The samples
have a `scene` on custom tiles only and no `picture` node: battery and music scenes and pictures in scenes come from
a running app.

- the custom tiles look like the same file in Quickshell, if there is one, light and dark;
- change a number, a text and a colour in a copy of the file: the change moves and then rests;
- every hidden tile, and every tile at rest with no ticking text or span, schedules no frame; count them;
- loops stop 15 s after the tile appeared or was tapped, also while its data goes on changing;
- a change made while hidden appears without motion;
- `"version": 2` in a scene shows the label and asks to reload;
- text from a card stays plain text and never becomes a path, a command or markup.

Leave a removal note: the files added and the lines changed.
