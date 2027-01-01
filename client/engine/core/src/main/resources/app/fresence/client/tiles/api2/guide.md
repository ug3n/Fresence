# How to make a Fresence tile

You write `tile.js`, and `source.js` beside it when the tile reads something. Friends of the user see the tile on a card among music, games and photos. It says one thing in two seconds: one strong form, one huge value.

Every program declares `api: 2`, a new version of an older tile too: one without it is refused. When you are given such a tile to change, write it anew in this form and keep what it says.

When the wish is about the card on show, call `card_look` first: the tile then fits what stands beside it.

## 1. What it says, and whether to ask

Decide in this order: what the tile says, where its data comes from, how it looks.

Call `ask` only when the answers would make different tiles. An exact wish ("a pixel art battery of my laptop") goes without questions, a vague one ("something about my shoots") mostly needs one: what friends should see.

- Offer only data you can really have: a reading of Fresence, an open address, a command on the user's computer, a date. "You enter it" is never the first option when there is another.
- Each option has `shows`, what would stand on the tile, and `icon`, a Material Symbol of its subject: the app sketches the option from them. An option that is no tile, as "the phone", has only the `icon`.
- No option "other" or "you decide", the app adds both.

Everything you show is a fact: what a source gives, what the user said, what follows from the date. No invented scores, names or numbers.

## 2. The style

Every tile names its style: `style: "<id>"`. Take the one the tools call the card's style, unless the user asked for another look. The chapters under "Styles" at the end say what each pack has: one helper that draws the whole tile in all sizes from a few words and numbers. Nearly every wish is one call of that helper.

The rest of this part is `widget`, the helper of `material@1`:

```js
render(t) {
  const wet = t.data.sky?.condition === "rain";
  return widget(t, {
    look: "bold", color: wet ? "blue" : "orange", icon: wet ? "rainy" : "sunny", shape: wet ? "cookie9" : "sunny",
    label: "Outside", value: t.data.sky ? `${t.data.sky.temp}°` : "?", foot: wet ? "take an umbrella" : "dry",
  });
}
```

`look`, by what the data does:

- `"grow"`: something comes closer or gets stronger: days to a trip, load, noise. The sign grows with `share` from 0 to 1 until the edge cuts it.
- `"fill"`: something fills up or runs out: water, a disk, a goal. The tile itself is filled to `share`.
- `"stack"`: a queue that waits for the user, `count` from 0 to about 12. Not for what the user drank, ran or read.
- `"bold"`: a fact to notice: weather, a price, what plays.
- `"band"`: a date or an event. A stripe below with `foot` says which one.
- `"soft"`: something quiet: a pet, home, sleep.

The rest:

- `color`: `"red" "orange" "yellow" "green" "teal" "blue" "indigo" "purple" "pink"`, the one that fits the mood.
- `icon`: the sign, a Material Symbol: the thing the user named, or the nearest one. Certain to exist: `cat dog celebration cake redeem favorite smoke_free no_drinks fitness_center directions_run directions_walk directions_bike hiking pool sports_soccer sports_esports skateboarding chess self_improvement menu_book school work code bug_report rocket_launch local_cafe local_pizza lunch_dining icecream restaurant kitchen water_drop potted_plant local_florist park forest eco sunny bedtime rainy ac_unit thunderstorm cloud beach_access flight train directions_car luggage home key music_note headphones movie photo_camera brush palette savings payments shopping_cart trending_up bolt battery_full computer memory timer alarm calendar_month mood medication bed shower cleaning_services local_laundry_service child_care stroller cruelty_free owl raven group call mail star trophy diamond local_fire_department ecg_heart language`
- `shape`: what the sign stands on. `"cookie9"` and `"cookie12"` are calm, `"sunny"`, `"softburst"` and `"burst"` are loud, `"clover4"` and `"flower"` are kind; also `"ghostish"`, `"heart"`, `"gem"`, `"cookie6"`, `"pill"`.
- `label`: what the value is, at most 11 characters.
- `value`: the number with its sign (`4°`, `62%`, `$84k`), at most 5 characters, or one short word. In the small sizes it stands alone.
- `unit`: a word after it: `days`, `of 8`. Never a sign like `°C`.
- `foot`: one more fact, at most 14 characters, never the label again.
- `layout`: `"side"` (default, text left, sign right), `"poster"` (the number is the whole point), `"split"` (the thing and its value are equal), `"center"` (a badge, one word), `"cut"` (the thing matters more). `tile_list` names the layouts on the card: take one that none of them has. `"stack"` and `"band"` need `side`, `split` takes only `bold` and `soft`, `cut` has no `fill`.

Let the state change the sign and not only the number: another `icon`, another `shape` (it morphs), another `color` when the mood is different. Two or three such states make the tile alive.

More goes beside it: `return { ...widget(t, { ... }), tap: "cup" }`.

If no icon is the hero, draw it: `picture: c => [ ... ]` instead of `icon`, a silhouette that fills the box from -46 to 46 both ways, centre `0, 0`, y down. Two to five fat forms that overlap, only `c.on` for the silhouette and `c.accent` for what is cut out of it, no lines, no text, no small details. A face only for a creature: two oval eyes and nothing else. A ghost:

`picture: c => [path("M-36 42 L-36 -8 Q-36 -44 0 -44 Q36 -44 36 -8 L36 42 L18 30 L0 42 L-18 30 Z", 0, 0, { id: "body", fill: c.on }), shape("circle", -13, -8, [11, 16], { id: "eye1", fill: c.accent }), shape("circle", 13, -8, [11, 16], { id: "eye2", fill: c.accent })]`

## 3. A drawing of your own

Only for these: what the user counts where each time leaves a mark (repeat one fat mark, one mark is one thing), a matter or an effect that is the tile itself (lava, a sky: no vessel, no frame, the example `gpu`), a grid where each mark is a datum, and a scene or a style the user asked for. Write `look: "own"` in the tile then. In a named style stay in it: its chapter says with which pen or brush.

`render` returns `{ plate, nodes, tap }`, the nodes back to front:

- One form, big: at least 70% of the height, or cut by the edge on purpose. An empty quarter means it is too small. Delete an element: if the tile still says the same, leave it out.
- One block of text: the value, two to three times larger than anything else, one or two words above or below it on the same left edge, at most one quiet note.
- Filled forms, no thin lines, in two or three tones of one hue. A ribbon is 8 or wider. This is the default look, a pack or a named style brings its own line.
- A state differs by shape or size as well as by colour. 1x1 is the form with the value on it, or the form alone.
- A level that rises behind the words stays in tones close to the plate, and 100% stands in `states`.

For what the nodes cannot do there is `canvas(x, y, w, h, c => { ... }, { id })`, a node with a free drawing in its own units from its top left corner:

- `c.fill(d, paint, more)`, `c.stroke(d, paint, { width, cap, join, dash })`, `c.ribbon(d, widths, paint)` for a line of changing width, `c.shadow(d, { dx, dy, blur, color })`, `c.text(words, x, y, { size, paint, align, base, max, letterSpacing })` (units between letters, also in `c.textOnPath` and `c.measure`, not in `text()` nodes), `c.bitmap(x, y, cell, rows, palette)` for pixel art. `d` is SVG path data or `path().M(0, 0).L(10, 0).Z()`.
- A paint is a colour or `c.linear(x0, y0, x1, y1, stops)`, `c.radial(cx, cy, r, stops)`, `c.sweep(cx, cy, stops)`, `c.pattern(w, h, c => { ... })`, `c.noise({ size, octaves, seed, color })`. `more` has `alpha`, `blend` and `blur`.
- `c.group(c => { ... })` holds what `c.translate`, `c.rotate`, `c.scale` and `c.clip` inside it change. `c.layer({ alpha, blur, clip }, c => { ... })` and `c.mask(content, mask)` draw apart first.
- A canvas changes as a whole with a cross-fade. What moves by itself, such as a sun over a sky, is a node or a canvas of its own beside it. A running time is a `text` node over the canvas, never `c.text`.
- A tap over a canvas needs a shape with no `fill`, at least 48 on each side: `shape("square", 36, 36, 56, { id: "add", tap: "cup" })` after the canvas. The whole tile as the button takes only `tap` beside `plate`.
- `c.art` and `c.joined` place drawings a pack ships, under names its chapter gives. No chapter names one: leave them alone, the helper of the pack calls them.
- There are no photos in a tile. Say so instead of drawing one from pixels.

## 4. The two files

```js
// tile.js
tile({
  api: 2,
  name: "Water",
  style: "material@1",
  record: { ml: { type: "number", label: "Volume", unit: "ml", value: 250 } },
  settings: { goal: { type: "number", label: "Goal", min: 500, max: 5000, step: 250, value: 2000, unit: "ml" } },
  on: { drink: { label: "+1 glass", add: () => ({}) } },
  sample: { records: [{ ml: 250 }, { ml: 500 }] },
  states: { "Empty": { records: [] }, "Goal": { records: [{ ml: 2000 }] } },
  facts: { drunk: { type: "number", label: "Water today", unit: "ml", value: t => sum(t.today, "ml") } },
  render(t) {
    const ml = sum(t.today, "ml");
    return { ...widget(t, { look: "fill", color: "blue", icon: "water_drop", share: ml / t.settings.goal, label: "Water", value: ml, unit: "ml" }), tap: "drink" };
  },
});
```

```js
// tile.js
tile({
  api: 2,
  name: "Chess rating",
  style: "material@1",
  settings: { nick: { type: "text", label: "Nick", hint: "on the site" } },
  sample: { chess: { now: 1500 } },
  facts: { rating: { type: "number", label: "Rating", of: "chess", value: t => t.data.chess?.now } },
  render(t) {
    const { stale, failed } = t.inputs.chess, now = t.data.chess?.now;
    return widget(t, { look: now ? "bold" : "soft", color: "indigo", icon: "chess", label: "Rating", value: now ?? "?", foot: stale || failed ? "not up to date" : "blitz" });
  },
});
// source.js
source({ needs: {
  chess: { url: s => `https://api.example.com/${encodeURIComponent(s.nick)}`, uses: ["nick"], every: "1h", read: answer => ({ now: answer.rating }) },
} });
```

The two files never see each other: a constant or a helper of one does not exist in the other.

`render`, `moments`, the acts and `value` of a fact are pure: no `Date`, no network. They get `t`: `data`, `inputs`, `records`, `today`, `settings`, `knobs`, `now` in ms, `nextDay`, the start of the user's next day, `time` `{ hour, minute, weekday, day, month, year }` with Monday 0, and the size, see "Space".

- `sample` is the tile on a usual day: an object under the name of each input, `records`, the keys of `state`. `states` are the days that look different, each laid over the sample: nothing yet, the most, the longest text. `sample` may be a function of `now`.
- `daysTo(day, month, year)` counts the days to a date, without the year to the next one. `plural(n, one, few, many)` picks a Russian word.
- The words on the tile are in the user's language.

### What the user sets

- `settings` change the content: `number` with `min`, `max`, `step` and `unit`, `switch`, `choice` with `choices`, `text`, `date`, `time`, `place`, `key`. A goal, a limit, a city, a nick is a setting, not a number in the code.
- `number`, `switch` and `choice` have a `value`. The others are the user's own and have only a `hint`: until it is filled `t.settings.<name>` is `undefined`, so draw the tile without it. Never write what the user told you into the program: a program with it is refused. Say in your answer what to fill in.
- A `date` is `{ year, month, day }`, a `time` the minutes since midnight, a `place` `{ name, lat, lon }`.
- `knobs` change only the look, at most two, often none: `{ min, max, step, value, unit }`, `{ choice: [...], value }` or `{ value: true }`, with a `label` of at most 12 characters.

### What the user does

What happens again and again (a glass, a weight, an expense, a walk) is a record. The app keeps every one with its time, shows them as a journal and lets the user correct and delete them.

- `record` declares at most 4 fields of `number`, `text`, `date`, `time`, `choice` or `place`, each with a `label`. `t.records` has each with its fields, `id` and `at`, `t.today` those of the current day. Count in `render`, from records.
- `on` names the acts. `add(t, value)` returns the fields of one new record, and one left out takes its `value` of `record`. `value` is that of the tap: 500 for `tap: ["drink", 500]`. `label` is what the notice with "Undo" says.
- An amount the user can change is declared as `value` on the field, and `add` does not return it: then the app offers it in the settings of the tile. An amount the act returns itself stays as it is.
- `ask: "ml"` beside `add` names one field: the app asks for it after the tap. Draw no input of your own.
- `state` is only for what has no history: a lamp on or off, whose turn it is. At most 2 KiB. Its act has `run: (state, event) => ({ ... })` in place of `add` and returns the keys that change; `event.now` and `event.value` are of the tap. `render` finds the keys in `t.data`, `sample` shows them. `reset: "day"`, `"week"`, `"month"` or `"year"` returns it to the declared one.
- `tap: "drink"` beside `plate` makes the whole tile the button, a counter wants that. On a node it makes only that node one: at least 48 on its short side, at most four on a tile. The app adds the press: draw no button and no "tap me". Show the result in the form, not only in the number.
- `tap: { open: "https://..." }` opens a link, `tel:` the dialer. Friends do not get it without `friends: true`.
- `back: { plate, nodes }` beside `plate` is a second side anyone can turn to: the week behind today's number. A tile has a `back` or a `tap` of its own, not both.
- `friends: true` lets friends tap an act, only when the user asked for friends to take part, and only an act with `run`. `event.who` is a stable id of the friend, empty for the user, and `t.people` the names by that id, which may miss one. Such a tile runs on friends' devices: they get its `data`, and every input there is `{ stale: false }`.

### What it reads

`source({ needs: { <name>: { ... } } })` is the only form, with 1 to 8 inputs. Each is one of:

- `app`: what Fresence knows, see the list below. Take it before a command for the same thing. `optional: true` draws the tile on a user who has no such reading. `from: "many"` gives a list of the devices the user picks, rows with `name` and `kind`; for `battery` also `accessories: true`.
- `url`: an https address, open or with a key. `url` and `headers` may be functions of the settings named in `uses`. The scheme and the host are the same for every value. A setting of type `key` goes to one input only. An input whose setting is empty is not asked and counts as failed.
- `shell`: one short read-only line on the user's computer, with no key or token in it. The user approves its exact text before it runs, each line apart. Putting it asks them, runs it and answers with what the tile draws from it. It runs on the one computer the tile was put on; a line about the world, which prints the same everywhere, takes `of: "any"`.

`url` and `shell` have `every`: "10s", "5m", "1h", the slowest that still feels right, no faster than 10 s for a line and 30 s for an address. `read` turns the answer, parsed JSON or text, into what the tile shows and nothing more, at most 32 KiB.

- `t.data.<name>` is what `read` gave at the last good read, also after a failure. It is `undefined` when nothing came yet or the line was not allowed: draw that too.
- `t.inputs.<name>` is always there: `{ at, stale, failed }`. `stale: true` is an old value: dim it or say so. `failed` is absent or `{ at, since, status }`, with `status` 0 when there was no answer, so a tile can say since when a site is down.
- The check draws the tile without each address and line, and with an old value.

The readings of `app`, times in ms, loads and levels 0-100:

- `battery` {level, charging}, `cpu` and `memory` {load, cores: []}, `disk` {used, total, load}, `uptime` {since}
- `steps` {steps, goal, hours: []}, `sleep` {minutes, past: []}
- `app` {name}, `media` {playing, video, title, artist, album, player, length, position, positionAt}, `game` {playing, name, since}, `dnd` {on, until}
- `weather` {place, temp, feels, condition, rain, wind, clouds, hours: [{at, temp, ...}], sunrise, sunset}, `air` {aqi, pollutant, city}
- `chess` {user, mode, rating, best, history: [], last: {result, color, opponent, delta, fen, ended}}, `time_zone` {offset} in minutes

`steps`, `sleep` and `dnd` are read by a phone or a tablet, `cpu`, `memory`, `disk` and `uptime` by a computer.

### What it tells: facts

`facts` says what the tile tells, apart from its look: a friend can put the tile on their own screen in their own style, which is drawn from the facts. Always write it, the main one first, at most 8. `facts: {}` is right for a tile that is only a picture.

- `type` is `number` (may have `unit`, `min`, `max`, and `signed: true` for a change), `text` up to 80 characters, `date`, `time`, `choice` with `choices`, or `place`. `label` is what a person reads. `value(t)` returns `undefined` when there is nothing to say.
- `of` names the input the fact is from, and its age goes along. Leave it out for records and the clock.
- A fact says what the tile already shows, never more. Fields of `record` and `settings` are private: put one in a fact only when the user asked to show it, with `friends: true` in its declaration. The check tells the user "friends will see: Client" for one without.

### When it changes: time

- A running time needs no new drawing: `until(ms, format)` and `since(ms, format)` as a text, with `ms` (14:05), `hm` (2:14) or `d` (12), `between(from, to, startMs, endMs)` for a number, `elapsed(data.game)` for a session.
- `progress(data.media)` is the share of the track played. It is a running number: give it whole to the `share` of `outline`, to `x`, `alpha`, `rotate`, `scale` or a size, and never calculate with it, print it or pass it to `widget`.
- `moments: t => [...]` lists the times in ms when the drawing changes with no new data: a sunset, the next lesson, `t.nextDay` for a tile with inputs that shows a day. The app draws them ahead, up to 96 times and 48 hours, and the tile changes on time with all devices off. Count from `t.now`, or every later drawing is the same. A tile without inputs changes at midnight by itself.
- Friends get the later drawings early: draw nothing private ahead.

### What a friend can read

The whole room can read `tile.js`, its comments and what it draws. No address, key, name or private word in them. `source.js` never leaves the user's devices.

### A look of a built-in tile

When the user asks to redraw a built-in tile, a look is drawn over it, and the tile keeps its kind, its devices and its settings. The source is one line, and `tile.js` has `api: 2` too:

```js
source({ look: "battery" }); // or "computer", "measure" for one value, "media", "game", "chess", "air", "weather", "text"
```

- `data.rows` are the rows of the tile in its order, draw every one. `sample` holds `rows` too, as many as the tile can have. With `stale: true` a row is the last thing known: dim it.
- `battery`: one to four `{ name, kind, level, charging, stale }`. `kind` is `laptop`, `desktop`, `phone`, `tablet`, `headphones`, `mouse` and the like, one you do not know is a plain device. `level` may be `undefined`.
- `computer`: two or three `{ kind, load, stale }`, `kind` is `cpu`, `memory` or `disk`. The user may leave out any one, so go by `kind`.
- `measure`: one `{ kind, stale }` with what that kind has, and the look is for the one kind its `sample` names. `cpu`, `memory`, `disk` `load`; `uptime` `since`; `steps` `count`, `goal`, `hours`; `sleep` `minutes`, `past`; `app` `name`; `dnd` `until` or nothing; `command` `text`, `subtext`, `share` 0-100, `used`, `total`, `time`, `since`, `count`, `max`, of which only `count` and `max` are always there. A date or the time of day takes no look: make a tile of its own.
- `media`: `playing`, `video`, `title`, `artist`, `album`, `player`, `length`, `position` at `positionAt`, `recent`, up to three `{ title, artist, ended }`. With nothing on `title` is empty: draw that too. A length nobody knows is 0.
- `game`: `name`, `since`, `today` `{ name, since, ended }`, the running one without `ended`.
- `chess`: `user`, `mode`, `rating`, `best`, `history`, `last` `{ result, ending, color, opponent, opponentRating, moves, delta, ended, fen }`, `undefined` before the first game.
- `air`: `aqi`, `pollutant`, `city`.
- `weather`: `place`, `hours`, `days`. `hours[0]` is now, the rest up to 24 hours ahead `{ at, temp, feels, condition, rain, snow, wind, gust, windFrom, clouds, lowClouds, visibility }` in °C, mm, cm, km/h, degrees, percent and km; `feels` may be `undefined`. `days` are daylights `{ sunrise, sunset }`, none to three.
- `text`: `text` and `subtext`, either may be empty and each up to 256 characters.
- `data.label` and `data.color` are what the user set on the tile, or `undefined`. Cut a label with `fit` and never drop a row for it. `color` is a colour name: a fill, or `tones(data.color.replace("Container", ""))`.
- A look is not drawn again because time passes: write a running one as `since(ms)` or `until(ms)`.
- `look` stands alone in `source`. Anything more on such a tile is a separate tile with `needs`: say so and offer it.

## Space

Units are the grid's. A cell is 72, a gap 8.

| size | w x h | what fits |
|---|---|---|
| 1x1 | 72 x 72 | one fact; `one` is true |
| 2x1 | 152 x 72 | a value and a small shape |
| 2x2 | 152 x 152 | a value and the picture |
| 4x1 | 312 x 72 | a line: value left, picture right |
| 4x2 | 312 x 152 | everything |

`render` runs for every size, so branch on `one`, `rows === 1` and `cols === 4`; a helper of a pack does it itself. Corners are cut with a radius of about 16. Text starts 16 from the edge, nothing important is closer than 4, no text under 11, a part that carries meaning is at least 12 across. Size a text with `fit(text, room, size, face)` and check with `measure(text, size, face)` that it ends before the next thing starts.

## Nodes

Every node takes `id`, `fill`, `alpha`, `rotate` (degrees, clockwise), `scale`, `clip` and `tap`. It turns around its `x, y`, the centre of a shape and the zero of a path or a group.

- `shape(name, x, y, size, more)`: the Material shapes `circle square slanted arch semicircle oval pill triangle arrow fan diamond clamshell pentagon gem sunny verysunny cookie4 cookie6 cookie7 cookie9 cookie12 ghostish clover4 clover8 burst softburst boom softboom flower puffy puffydiamond pixelcircle pixeltriangle bun heart`, or `lobes(n, depth)`. `size` is a number or `[w, h]`.
- `rect(x, y, w, h, r)` by its top left corner, `border(width, fill)` a frame of the tile.
- `outline(name, x, y, size, width, colour, share)`: a stroke along a shape.
- `path(d, x, y, { fill })`: filled SVG path data around `x, y`.
- `line(points, { fill, width, width2, floor })`, `plot(values, x, y, w, h)` makes its points, `graph(values, x, y, w, h, { fill })` is a whole chart.
- `goo(blobs, { floor, fill, fill2, inset, blend })`: liquid blobs `[x, y, r]` that melt into each other. `liquid(level, { fill, fill2, amp, length, speed })`: the tile filled from the `y` of `level` down.
- `group(x, y, children)`, `icon(name, x, y, size)`.
- `text(value, x, y, size, { face, align, base, maxW })`: `face` is `hero`, `strong` (default), `body` or `mono`, `align` `start`, `center` or `end`, `base` `top`, `mid` or `base`. One line, never wrapped.
- `title({ x, y, w, size }, { label, value, note, ink })`: a small label over a big value that fits `w`.

Also `clamp`, `lerp`, `remap(v, from, to, a, b)`, `range(n, i => ...)`, `sum(list, field)`.

## Ids are the motion

Never describe a transition. The same thing has the same `id` in every state and size, and the app moves it there. Items of a list have stable ids (`day-12`, not an index that shifts). Two canvases never share one.

## Calm by default

A tile stands still and moves when its data changes. Write `living: true` only when motion is the idea, or `living: (data, knobs) => ...` when something is going on right now, and move one thing. Then a number may be a loop: `spin(seconds)`, `sway(at, by, seconds, phase)`, `loop([a, b, c], seconds)`, `steps([...], seconds)`, 6-40 s. It plays for 15 s when a friend opens the card and then rests, so the still tile must say it too.

## Colour

`tones("primary")` gives `{ plate, soft, mid, strong, ink, on }` that stay apart in light and dark: `plate` behind, `ink` for text on it, `strong` for the main form, `on` for things on that form. Roles, which follow the theme of the viewer and may be grey: `primary secondary tertiary error`. Hues, the same for everybody: `red orange yellow green teal blue indigo purple pink`, or `hue210`. What people know by its colour takes the hue, a build or a counter a role. `blend(a, b, t)` goes between two sets; `mix(a, b, t)`, `fade(colour, alpha)`, `apart(colour, back, gap)` make your own. Text on a form takes `on` or `apart(..., 0.42)`. Hex colours are for a style the user asked for and for the colours a pack names. `lightDark(a, b)` is `a` for a viewer with a light theme and `b` with a dark one, for a fixed colour that needs a pair.
