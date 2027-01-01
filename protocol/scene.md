# Scenes

A scene is what a custom tile shows. `fresence get|watch --scenes` puts it in `scene` of a tile; battery and music
tiles carry one too. Fields are in [`local_api.json`](json/schema/local_api.json), from `ApiScene` down.

`scene.mjs` is the player for programs outside the app: it decides what each node looks like at a moment, when the
next frame is due and which node a tap hits. It is in the shell module (`lib/app/resources/shell` of the installed
app, `client/apps/desktop/shell/` in the repository) and imports no toolkit. `FresenceScene.qml` and
`FresenceTile.qml` beside it are the reference for the rules around it.

## Units

A scene has its own units: a grid cell is 72, the gap 8, so a 2x2 tile is 152x152. `width` and `height` give the
size. The painter scales by `unit = min(w / width, h / height)` pixels and centres the tile. The plate fills the
tile in the `plate` colour with rounded corners (radius 22, times `unit`) and clips everything.

## Nodes

A node has an `id`, at most one body (`group`, `shape`, `path`, `line`, `goo`, `liquid`, `text`, `icon`,
`picture`) and common fields. `x`, `y` (0) place it in its parent, `scale` (1) and `rotate` (degrees, 0) turn it
about that point, `alpha` (1) applies with everything inside. Its body draws around its own (0, 0). Siblings paint
in order; a node paints its picture, its shapes, its text, then its children.

| Body | Notes, defaults in brackets |
|---|---|
| `shape` | centred; `shape` [circle], `w` [40], `h` [w]; `stroke` with `width` [2]; `trim` `[from, to]` of the outline, 0-1; `gradient` `linear` or `radial` from `fill` to `fill2`, `angle` in degrees [90] |
| `path` | SVG path data in scene units, filled by the nonzero rule |
| `line` | `points` `x1, y1, x2, y2...` stroked in `fill`, smoothed unless `straight`; `width` [4], `width2` [width] tapers to the end; `floor` fills the area down to that `y`, shading into `fill2` |
| `goo` | circles that merge: `blobs` `x, y, r...`, `blend` [12], `floor` adds a pool from that `y` to the bottom, `wave` [1.5] and `speed` [1] move its surface; `fill2` is an inner layer `inset` [6] inside |
| `liquid` | waves over the width of the tile: `level` [half the height], `amp` [2.5], `length` [80], `speed` [1.2]; `fill2` is a second wave behind |
| `text` | `text`, `face` [`strong`; `body`, `hero`, `tall`, `wide`, `light`, `mono`], `size` [16], `align` [`start`], `base` [`base`: `y` is the baseline; `mid`, `top`]; `max_w` shrinks the text to fit, or with `lines` 1 or 2 keeps the size, wraps and ends with an ellipsis |
| `icon` | a Material Symbols name in `text`, a glyph only with `face` `icon`: without it the name is written out in `strong`; `align` [`center`], `base` [`mid`] |
| `picture` | `path` (https or an absolute file) cut to the middle of `w` [40] by `h` [w], `saturation` [1]. Only in scenes the app built |
| `group` | `children` only |

`clip` is a `shape` or `path` node that cuts the node and its children to its inside, or with `out` to its outside.
Of its transform only `x` and `y` apply.

Text may hold `{until:<epoch ms>:<ms|hm|d>}` and `{since:...}`, replaced with the time left or passed: `m:ss`,
`h:mm` or days.

## Colours

`fill`, `fill2`, `stroke` and `plate` are strings:

- a role of the palette, such as `primary` or `surfaceContainerHigh`;
- a hue: `red`, `orange`, `yellow`, `green`, `teal`, `blue`, `indigo`, `purple`, `pink` or `hue0`-`hue359`, also as
  `blueContainer`, `onBlue`, `onBlueContainer`;
- `none`, `#rrggbb`, `#aarrggbb`;
- `role@0.5` (alpha), `mix(a,b,share)`, `apart(colour,back,gap)`: `colour` moved in lightness until it stands `gap`
  from `back`;
- `light-dark(a,b)`: `a` when the viewer's `surface` is light, `b` when it is dark.

An unknown name is `primary`. The viewer's theme decides roles and hues, so one scene looks different on two
screens. The player returns colours as `#aarrggbb` (alpha first), or `transparent`.

## Changes

A surface passes every new `scene` of a tile to the same player. Nodes are the same thing when they share an `id`
within one parent and have the same body kind. For such a node:

- numbers spring from the old value: `alpha`, `speed` and `saturation` without overshoot, the rest with a slight one;
- colours spring through OKLab; the outline of a `shape` or `line` with the same number of points, and a `path`
  with the same commands, morph point by point;
- changed characters of a text roll, a picture cross-fades once the new one has loaded;
- `delay` in ms holds the change back.

A new node fades in, growing unless it is text, goo or liquid; a removed one fades out beneath the rest. A new tile
size springs too, without delays. The first scene of a player is drawn as it is.

## Loops and time

A number may be `{"loop": {keys, seconds, phase, ease}}`: it goes round `keys` every `seconds`, `smooth` (two keys
swing as a sine), `linear` or `step`. Liquid, and goo with a `floor`, move by themselves unless `speed` is 0. All
of these run on the player's own clock, which turns only while the tile is awake, speeds up and eases to a stop, so
a resting tile holds the frame it stopped at.

`{"span": {from, to, start_ms, end_ms}}` follows the wall clock and is redrawn once a second until it ends.

The player answers when to draw again: at once while something settles, in 32 ms while loops run, at the next
change of a ticking text or span, or never.

## What a surface owes

The player has no window, timer or input. The surface:

- draws only while the tile is seen, and no frame the player did not ask for;
- on a desktop, in calm motion, the default, keeps a tile awake for 15 s after it appears, is uncovered or is tapped,
  and only the last such tile with loops; new data plays its change and does not keep it awake; "always" motion
  keeps every seen tile awake; the user chooses;
- shows a scene that arrived while the tile was hidden without playing the change;
- while the app is closed, keeps it at 0.45 opacity with its loops stopped, ticking texts and spans going on; a
  `stale` tile is at 0.45 too;
- drops at once the player of a tile that left the card, with all it holds.

## Taps

A node or the whole scene may have a `tap`: `act` with a `number` or a `text`. The player finds the node under a
point, giving each at least 48 px a side, the later one over the earlier. Then:

1. A node with a tap was hit: send its tap.
2. Else the scene has a `back`: turn to it, or back to the front. Nothing is sent.
3. Else the scene has a `tap`: send it.

`back` is a second side with its own `plate` and `nodes` at the same size. Turning is a change like any other, shown
with its motion. It turns to the front after 6 s without a touch, when hidden (and is found there without motion),
and when a new scene has no `back`.

Taps act only on the user's own card (`me` of the person): `fresence act <room> <tile> <act> [value]`, the value a
number as it is and a text in JSON quotes. A non-zero exit means it failed; show that and keep the scene. Success
prints nothing, or a line saying that another device of the user draws the tile: it changes once that device does.

On another person's card a tap that would be sent does nothing, and does not turn the tile either; turning to the
`back` works on every card. `friends` of a tap is for the app alone: `fresence act` names no person.

## A newer scene

`scene.version` is absent for 1. A new node kind or optional field leaves it: a player skips a node it does not know
and draws the rest. A changed meaning of a field raises it, and a player of a lower version draws no part of the
scene. It shows the label of the tile and asks the user to reload the surface, since the module updates with the
app. `readable(scene)` of `scene.mjs` tells.
