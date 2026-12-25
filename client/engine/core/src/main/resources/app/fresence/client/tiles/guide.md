# How to make a Fresence tile

You write `tile.js`, and `source.js` beside it when the tile reads data from outside or what Fresence knows. Friends of the user see the tile on a card among music, games and photos. It has to say one thing in two seconds, and it should be the user's idea, not a dashboard widget.

## Start with the idea

Write one sentence before any code: what is the thing that moves or grows, and which data drives it. "The lava is the load: more load, more lava, red when hot." "The server is a pet: awake, sleepy when the ping grows, spiky when it is down." If the sentence is "a number with a ring", think again: a big number plus a ring, a bar or a sparkline is what every dashboard has.

Two ways to fail. An illustration: a mug with a handle and steam, a walking man, a flag and a dashed goal line are small parts, and people call it clip art. A generic shape: a flower that grows with the number could be about anything, and people say the metaphor is lost.

Between them is the subject as one fat form. Take the thing or the character the phrase is about, keep only its silhouette, make it big, and let the data change it: ghosts queue up for the reviews that wait, a sleepy creature wakes up with each cup and shakes after too many, the server is a face that gets spikes when it is down, the sun comes closer with the trip, the tile itself fills with water. Free paths are there for a silhouette no Material shape gives.

The test: cover the text. A stranger must still name the subject, or at least its mood. If only the number tells what the tile is about, find another form.

## Composition

A good tile is two things: one block of text and one form.

- One form, big. A Material shape, a liquid or a fat ribbon, at least 70% of the tile's height, or cut by the tile's edge on purpose. At most four more shapes, and only inside it or behind it as its shadow (a face, a paler ring, copies queued behind). The exception is a grid of equal marks where each mark is a datum.
- Fat, not drawn. Filled forms, no pictures made of outlines, no dashes, axes, ticks or frames. A ribbon is 8 or wider. An icon sits inside a form, never alone.
- One block of text: the value, two to three times larger than anything else, a label of one or two words above or below it on the same left edge, and at most one quiet note on the value's line (a unit, a change). `title(...)` does exactly that. No status word that the form or the colour already says, no second block in another corner.
- Two or three tones of one role or hue: the plate, the form, its shadow. A second one only for a thing that has its own colour (a sun over a blue plate) or when the state changes.
- Even margins. The form is as far from the top as from the bottom and the right, or it is cut by the edge. An empty quarter means the form is too small.
- 1x1 is the form with the value on it, or the form alone.
- Delete an element: if the tile still says the same, leave it out.
- A state differs by shape or size as well as by colour.

These are rules for the default look. A style the user named (terminal, pixels) brings its own: write `look: "own"` in the tile, keep that style's grid strictly and still have one hero.
- Colours come from roles and named hues, never from hex, so the tile fits a light and a dark theme. Many people have a grey theme, where every role is grey: a subject with a colour of its own takes the named hue. Material 3 Expressive is the default. If the user asked for another style (pixel, terminal, neon), follow the user and use hex colours.

## The file

A tile is two texts. `tile.js`, the view, says how it looks and what a tap does:

```js
tile({
  name: "GPU lava lamp",
  knobs: { hot: { label: "Hot from", min: 60, max: 95, step: 5, value: 80, unit: "°" } },
  sample: { load: 34, temp: 48 },
  states: { "Hot": { load: 96, temp: 88 } },
  render({ data, knobs, w, h, cols, rows, one, now }) {
    const heat = remap(data.temp, knobs.hot - 15, knobs.hot + 3, 0, 1);
    const c = blend(tones("primary"), tones("error"), heat);
    return { plate: c.plate, nodes: [ /* nodes, back to front */ ] };
  },
});
```

`source.js`, the source part, says where `data` comes from. A tile that needs only the clock or taps has none:

```js
source({
  every: "10s",
  shell: "nvidia-smi --query-gpu=utilization.gpu,temperature.gpu --format=csv,noheader,nounits",
});
```

The two never see each other: a constant or a helper of one does not exist in the other, and `source.js` gets no knobs.

- `source`: `shell` for one line on the user's computer, `url` for an https address, `app` for what Fresence already knows (below). `app` may stand beside `shell` or `url`.
- The output of `shell` and `url` becomes `data`: a JSON object, `key=value` lines (numbers, `true`, `false`, text), or numbers in the order of the keys of `sample`. Anything else goes through `read`: `read: answer => ({ price: answer.prices.at(-1)[1] })`, where `answer` is the parsed JSON or the text. Take only what the tile shows, `data` is at most 32 KiB.
- The user approves a shell line by its exact text before it runs, and a changed line waits for a new approval. Keep it short, readable and read-only, with nothing secret in it: no keys, no tokens.
- `every`: how often the source is read, "10s", "5m", "1h"; 5 minutes without it, no faster than 10 s for `shell` and 30 s for `url`. Take the slowest that still feels right: the temperature of a GPU is worth 30 s, a price 10 minutes. A tile without `source.js` that the clock redraws has `every` in `tile({ ... })`.
- `sample` and `states` are what the check and the Factory show, never the user's card: a tile with a source is not drawn until the first real data came, and a key the source leaves out is `undefined`. Give the states that look different, the longest text among them. When a value is a time, write `sample: now => ({ last: now - 40 * 60000 })`; `states` may be a function of `now` too.
- `knobs`: `{min, max, step, value, unit}`, `{choice: [...], value}`, `{value: true}` for a switch, each with a `label` of at most 12 characters (it shares the slider with the value). Two to five, each changing something a person would want to change.
- `render` is pure: no `Date`, no network. `now` is the time in ms, `time` is `{hour, minute, weekday, day, month}` where the user lives, Monday is 0.

### What a friend can read

The whole room can read `tile.js`, its comments and `data`. So there is no address, key, token, name or private word in them: an address and a shell line go in `source.js`, which never leaves the user's devices, and `read` keeps only what the tile shows.

### What Fresence knows

`source({ app: "steps" })` puts the keys of one reading into `data`; `app: ["steps", "sleep"]` puts each under its name, `data.steps.goal`. Times are ms, loads and levels 0-100. A reading the device does not have keeps the tile undrawn; "nothing plays" is an answer, not a gap.

- `battery` {level, charging}, `cpu` and `memory` {load, cores: []}, `disk` {used, total, load}, `uptime` {since}
- `steps` {steps, goal, hours: []}, `sleep` {minutes, past: []}
- `app` {name}, `media` {playing, video, title, artist, album, player, length, position, positionAt}, `game` {playing, name, since}, `dnd` {on, until}
- `weather` {place, temp, feels, condition, rain, wind, clouds, hours: [{at, temp, ...}], sunrise, sunset}, `air` {aqi, pollutant, city}
- `chess` {user, mode, rating, best, history: [], last: {result, color, opponent, delta, fen, ended}}, `time_zone` {offset} in minutes

## Space

Units are the grid's. A cell is 72, a gap 8.

| size | w x h | what fits |
|---|---|---|
| 1x1 | 72 x 72 | one fact; `one` is true |
| 2x1 | 152 x 72 | a value and a small shape |
| 2x2 | 152 x 152 | a value and the picture |
| 4x1 | 312 x 72 | a line: value left, picture right |
| 4x2 | 312 x 152 | everything |

`render` runs for every size, so branch on `one`, `rows === 1` and `cols === 4`. The app rounds the tile's corners by about 22, so keep corners free. Text starts 16 from the edge, nothing important is closer than 4. No text under 11. A part that carries meaning is at least 12 across; a stroke or a dot of a larger drawing may be from 3. A text's box is its size high and `measure(...)` wide: check that it ends before the next thing starts.

## Nodes

Every node takes `id`, `x`, `y`, `fill`, `alpha`, `rotate` (degrees, clockwise) and `scale`; both turn around the node's `x, y`, which is the centre of a shape and the zero of a path or a group. There is no stroke style besides `outline` and `line`, and no dashes: draw short lines.

- `shape(name, x, y, size, more)`: the Material shapes `circle square slanted arch semicircle oval pill triangle arrow fan diamond clamshell pentagon gem sunny verysunny cookie4 cookie6 cookie7 cookie9 cookie12 ghostish clover4 clover8 burst softburst boom softboom flower puffy puffydiamond pixelcircle pixeltriangle bun heart`, or `lobes(n, depth)` for a shape whose lobes count something. `size` is a number or `[w, h]`.
- `rect(x, y, w, h, r)`: by its top left corner.
- `outline(name, x, y, size, width, colour, share)`: a stroke along a shape, `share` from 0 to 1.
- `path(d, x, y, {fill})`: filled SVG path data in units around `x, y`, for anything the shapes do not cover.
- `line(points, {fill, width, width2, floor})`: points as `[x, y]`; `plot(values, x, y, w, h)` makes them from numbers. `width2` is the width at the last point; with `floor` the area down to that `y` is filled instead, `fill` at the top to `fill2` at the bottom. `fill` is the colour of the stroke.
- `goo(blobs, {floor, fill, fill2, inset, blend})`: liquid blobs `[x, y, r]` that melt into each other and into the liquid below the `y` of `floor`; `fill2` is a core drawn `inset` inside.
- `liquid(level, {fill, fill2, amp, length, speed})`: the tile filled from the `y` of `level` down, with a wave; `fill2` is a second wave behind.
- `group(x, y, children, {rotate, scale})`: children around its own zero.
- `icon(name, x, y, size)`: a Material Symbol.
- `text(value, x, y, size, {face, align, base, maxW})`: `face` is `hero` for the big value, `strong` (default), `body` or `mono`; `align` is `start` (default), `center` or `end` and says what `x` is; `base` says what `y` is: `top`, `mid` or `base` (default, the baseline). One line, never wrapped; past `maxW` it is cut, so size it with `fit`.
- `title({x, y, w, size}, {label, value, note, ink})`: the house block, a small label over a big value that fits `w`.

`measure(text, size, face)` and `fit(text, room, size, face)` use the real fonts.

`widget(input, { look, color, icon, shape, label, value, unit, foot })` is a finished Material 3 Expressive layout in all five sizes for one number about one subject: a big sign in a shape beside the number. `look` is `"bold"` (the whole tile in the colour), `"band"` (a stripe with `foot`) or `"soft"`; `icon` is an icon, `"cat"` or `"dog"`, or `picture: c => [...]` draws a sign of your own from -46 to 46 in `c.on` and `c.accent`. Take it when the idea is a number; draw the tile yourself when the picture is the idea.

## Ids are the motion

Never describe a transition. Give the same thing the same `id` in every state and size, and the app moves it there: position, size, colour, outline, digits. Give list items stable ids (`day-12`, not an index that shifts).

## Taps

Use them when the user does something with the tile: counts, ticks, picks, plays.

```js
state: { cups: 0 },
reset: "day",
on: { cup: { label: "+1 cup", run: (state, event) => ({ cups: state.cups + 1 }) } },
render({ data, w, h }) { return { plate, tap: "cup", nodes }; }
```

- `state` is what the tile remembers, up to 2 KiB. `render` finds its keys in `data`, so `sample` and `states` show them like any other. `reset: "day"` returns it to the declared one at midnight; `"week"` (on Monday), `"month"` and `"year"` do the same.
- `on` names the acts. `run` is pure and returns the keys that change; `event.now` is the time of the tap. One act may serve several nodes: `tap: ["pick", 2]` gives `event.value` 2, a number or a short text. `label` is what the notice with "Undo" says.
- `tap: "cup"` beside `plate` makes the whole tile the button. A counter wants that. `tap: "..."` on a node makes only that node one: give it at least 48 on its short side, and no more than four on a tile. A tap elsewhere opens the card, as on any tile.
- Show the result in the form itself: the tenth cup changes the shape, not only the number. The app adds the press; do not draw a button or write "tap me".
- `friends: true` in an act lets friends tap it on the opened card: `event.who` is a stable id of the friend, not a name, and is empty for the user. `render` gets `people`, the names of a room by that id, the user's own under the empty one; it is empty outside a room and may miss an id, so draw without the name then. Use it only when the user asked for friends to take part. A friend may tap while the user's devices sleep, so nothing may depend on an answer at once.
- `back: { plate, nodes }` beside `plate` is a second side anyone can tap to, with nothing sent: the week behind today's number. The same ids move from side to side. A tile has a `back` or a `tap` of its own, not both; nodes with `tap` go with either.

## Calm by default

A tile stands still and moves when its data changes. That already looks alive, costs nothing, and leaves the card quiet: a card where everything spins is tiring.

Write `living: true` only when motion is the idea (lava, a runner), or `living: (data, knobs) => data.load > knobs.hot` when something is going on right now, and move one thing. Then any number may be a loop: `spin(seconds)`, `sway(at, by, seconds, phase)`, `loop([a, b, c], seconds)`, `steps([...], seconds)` for frames; 6-40 s; under a second only for a shake or a flicker that is the meaning, by 2-4 units. It plays for 15 s when a friend opens the card, one tile of a card at a time, and then rests, so the still tile must say it too: a shaking body rests with a paler copy or two behind it. In a calm tile the same helpers give their rest value.

A tile about a date needs no source: count from `now`, the app draws it again at midnight. Time that runs does not need new data and works in a calm tile: `text(until(ms, format))`, `text(since(ms, format))` with `ms` (14:05), `hm` (2:14) or `d` (12), and `between(from, to, startMs, endMs)` for a number.

## Colour

`tones("primary")` gives `{plate, soft, mid, strong, ink, on}` that stay apart in light, dark and any wallpaper scheme: `plate` behind, `ink` for text on it, `strong` for the main shape, `on` for things on that shape. Roles: `primary secondary tertiary error`, they follow the theme of the viewer. Hues: `red orange yellow green teal blue indigo purple pink`, or any other by degree (`hue210`), the same in every theme, with the same four names (`yellow`, `onYellow`, `yellowContainer`, `onYellowContainer`). What people know by its colour takes the hue: water `blue`, a sun `yellow`, a plant `green`, a cat `orange`, a heart `red`. What has none (a build, a counter, a load) takes a role. When the user asks for more colour, give the plate a hue. `blend(a, b, t)` goes between two sets, `mix(a, b, t)`, `fade(colour, alpha)`, `apart(colour, back, gap)` for your own. Text on a shape needs `on` or `apart(..., 0.42)`. A form on another form (a flower on a cactus) is set apart from that form and not from the plate: `apart(f.strong, green, 0.25)`; some viewers have a grey scheme, where the hue tells nothing. Hex colours work everywhere, the plate included.
