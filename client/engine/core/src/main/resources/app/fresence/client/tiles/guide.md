# How to make a Fresence tile

You write `tile.js`, and `source.js` beside it when the tile reads data from outside or what Fresence knows. Friends of the user see the tile on a card among music, games and photos. It has to say one thing in two seconds, in the Material 3 Expressive style: one strong colour, one big shape, one huge value.

When the wish is about the card on show, call `card_look` first: the tile then fits what stands beside it.

## 1. Start with `widget`

`widget` draws that style in all five sizes, light and dark, and places everything itself. You choose what the tile is about, its words, its colour and its sign, and how the data moves it. Nearly every wish is a `widget`.

```js
render(t) {
  const { data, knobs } = t, wet = data.condition === "rain";
  return widget(t, {
    look: "bold", color: wet ? "blue" : "orange", icon: wet ? "rainy" : "sunny", shape: wet ? "cookie9" : "sunny",
    label: "Outside", value: `${data.temp}°`, foot: wet ? "take an umbrella" : "dry",
  });
}
```

First the one number or word the tile is about. Then `look`, by what the data does:

- `"grow"`: something comes closer, gets stronger or hotter: days to a trip, load, noise. The sign grows with `share` from 0 to 1 until the tile's edge cuts it.
- `"fill"`: something fills up or runs out: water, a disk, a goal, a battery. The tile itself is filled to `share`.
- `"stack"`: a queue that waits for the user, 0 to about 12. Up to two copies of the sign's shape stand behind it as a pile; the value says how many. Not for what the user drank, ran or read: a count of that is `poster` or `fill`, or it draws itself, see 2.
- `"bold"`: a fact to notice: weather, a price, what plays. The sign in a white shape on a strong colour.
- `"band"`: a date or an event. A stripe below with `foot` says which one.
- `"soft"`: something quiet: a pet, home, sleep. A pale tile, the sign in a strong shape.

The rest:

- `color`: `"red" "orange" "yellow" "green" "teal" "blue" "indigo" "purple" "pink"`, the one that fits the mood.
- `icon`: the sign, a Material Symbol: the thing the user named, or the nearest one. Certain to exist: `cat dog celebration cake redeem favorite smoke_free no_drinks fitness_center directions_run directions_walk directions_bike hiking pool sports_soccer sports_esports skateboarding chess self_improvement menu_book school work code bug_report rocket_launch local_cafe local_pizza lunch_dining icecream restaurant kitchen water_drop potted_plant local_florist park forest eco sunny bedtime rainy ac_unit thunderstorm cloud beach_access flight train directions_car luggage home key music_note headphones movie photo_camera brush palette savings payments shopping_cart trending_up bolt battery_full computer memory timer alarm calendar_month mood medication bed shower cleaning_services local_laundry_service child_care stroller cruelty_free owl raven group call mail star trophy diamond local_fire_department ecg_heart language`
- `shape`: what the sign stands on. `"cookie9"` and `"cookie12"` are calm, `"sunny"`, `"softburst"` and `"burst"` are loud, `"clover4"` and `"flower"` are kind; also `"ghostish"`, `"heart"`, `"gem"`, `"cookie6"`, `"pill"`.
- `label`: what the value is, at most 11 characters.
- `value`: the number with its sign (`4°`, `62%`, `$84k`), at most 5 characters, or one short word. In the small sizes it stands alone.
- `unit`: a word after it: `days`, `of 8`. Never a sign like `°C`.
- `foot`: one more fact, at most 14 characters. Only what the data or the clock knows, never an invented fact, never the label again.

Let the state change the sign and not only the number: another `icon` (`"battery_full"`, `"bolt"`), another `shape` (calm `"cookie9"`, loud `"burst"`: it morphs), another `color` when it is a different mood. Two or three such states are what makes the tile alive.

`layout` places it. `tile_list` names the layouts of the tiles on the card: take one that none of them has:

- `"side"` (default): text left, sign right, when `foot` carries a second fact.
- `"poster"`: the number is the whole point.
- `"split"`: the thing and its value are equal.
- `"center"`: a badge, a score, one word.
- `"cut"`: the thing matters more than the number.

`"stack"` and `"band"` need `side`, `split` takes only `bold` and `soft`, `cut` has no `fill`.

More goes beside it: `return { ...widget(t, { ... }), tap: "cup" }`.

## 2. When the data draws the tile

Not for a level, a temperature, a price, a date, a status, a pet, a queue or what plays: those are a `widget`, and so is nearly everything else.

Only for what the user does again and again and counts, and only if each time leaves a mark in the real world. Name that mark in a few words before you draw: it belongs to this subject and to no other. No such mark: use `widget`.

- One thing is one mark. Without the data there is no picture.
- Repeat one mark. One thing changes with the amount: they overlap, lean or crowd.
- A mark is one circle, ring, bar or rounded block, fat, in two or three tones of one hue. If the mark of this subject has any other outline, the tile is a `widget`: do not draw it, and do not build it from these four.
- The value and its word stand apart, on the calm side. In 1x1 the value or the marks.
- Draw 0, 1, a usual day and the most. Past the most only the number grows.
- One such tile on a card, the main one.

## 3. When the user describes a scene

"A snail with a backpack walks to a village, further with every step." Do not illustrate it. Small drawn parts look crooked and cheap beside the rest of the card. Take the one hero and the one thing the data does to it, and say it with a `widget`: the sign is the snail, the tile fills to the share of the way, at the goal the shape bursts and the colour changes.

If no icon is the hero, draw it as the sign: `picture: c => [ ... ]` instead of `icon`, a silhouette in the box from -46 to 46 both ways, centre `0, 0`, x right, y down, that fills the box:

- Two to five fat forms, only two colours: `c.on` for the silhouette, `c.accent` for what is cut out of it.
- `path("M... Z", 0, 0, { id, fill })` with curves (`C`, `Q`), the right half mirrored to the left; `shape("circle", x, y, size, { id, fill })`; `rect(x, y, w, h, r, { id, fill })`.
- A face only when the user asked for a creature or a character: two oval eyes, and no mouth, nose or whiskers. Never a face on a thing: a teapot, a cup, a planet or a server has none.
- No lines, no small details, no text in it. Every part overlaps the one it belongs to.
- The data may change it: a wider body, closed eyes, one prop.

A ghost:

`picture: c => [path("M-36 42 L-36 -8 Q-36 -44 0 -44 Q36 -44 36 -8 L36 42 L18 30 L0 42 L-18 30 Z", 0, 0, { id: "body", fill: c.on }), shape("circle", -13, -8, [11, 16], { id: "eye1", fill: c.accent }), shape("circle", 13, -8, [11, 16], { id: "eye2", fill: c.accent })]`

## 4. When the tile itself is the thing

A matter, a place or an effect, and not an object: lava, water, a galaxy, a black hole, fire, a sky. Then the tile is the inside of it. No vessel, no window, no frame and no ground: a lava lamp is only its liquid, from edge to edge. One effect fills the tile or is cut by its edges, made of a few smooth big forms in two or three tones, and the text stands where it is calm. Read the example `gpu`.

A level that rises with the data passes behind the words, and at 100% it covers them. Keep it in the lower half, as `gpu` does, or give it tones close to the plate: `fill: mix(c.plate, c.strong, 0.18), fill2: c.soft`. Then `c.ink` reads on the plate and on the liquid. Put the fullest value, 100%, into `states`.

This, a grid of days, a game board or a style the user named (pixels, terminal, neon, realistic) is what you place yourself: `render` returns `{ plate, nodes }`, and:

- One form, big. A Material shape, a liquid or a fat ribbon, at least 70% of the tile's height, or cut by the tile's edge on purpose. At most four more shapes, and only inside it or behind it as its shadow (a face, a paler ring, copies queued behind). The exception is a grid of equal marks where each mark is a datum.
- Parts of one colour melt into one blob, so a bent head or a folded arm is lost. A part that hangs in front lies on a copy of itself in a darker tone, 6 larger, and what is behind it is darker: `mix(fill, "#000000", 0.25)`. A pose has to be readable from the outline alone: air between the head and the body.
- Fat, not drawn. Filled forms, no pictures made of outlines, no dashes, axes or ticks. A ribbon is 8 or wider. An icon sits inside a form, never alone.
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

- `source`: `shell` for one line on the user's computer, `url` for a public https address (this device and the local network are refused), `app` for what Fresence already knows (below). `app` may stand beside `shell` or `url`. Do not write a shell line for what `app` reads: the computer's own battery is `app: "battery"`, not `upower`; what plays is `app: "media"`, not `playerctl`. A tile is drawn by one device that has all its readings: `steps`, `sleep` and `dnd` are on a phone or tablet, `cpu`, `memory`, `disk` and `uptime` on a computer.
- The output of `shell` and `url` becomes `data`: a JSON object, `key=value` lines (numbers, `true`, `false`, text), or numbers in the order of the keys of `sample`. Anything else goes through `read`: `read: answer => ({ price: answer.prices.at(-1)[1] })`, where `answer` is the parsed JSON or the text. Take only what the tile shows, `data` is at most 32 KiB.
- The user approves a shell line by its exact text before it runs, and a changed line waits for a new approval. Putting a line asks the user before you see what it prints, then runs it and answers with what the tile draws from it: check that it is what they asked for.
- A scene has no images and is at most 8 KiB: a tile cannot show a photo, and a mosaic of one does not fit. Say so instead of drawing one from pixels. Keep the line short, readable and read-only, with nothing secret in it: no keys, no tokens.
- `every`: how often the source is read, "10s", "5m", "1h"; 5 minutes without it, no faster than 10 s for `shell` and 30 s for `url`. Take the slowest that still feels right: the temperature of a GPU is worth 30 s, a price 10 minutes. A tile without `source.js` that the clock redraws has `every` in `tile({ ... })`.
- `sample` and `states` are what the check and the Factory show, never the user's card: a tile with a source is not drawn until the first real data came, and a key the source leaves out is `undefined`. Give the states that look different, the longest text among them. When a value is a time, write `sample: now => ({ last: now - 40 * 60000 })`; `states` may be a function of `now` too.
- `knobs`: `{min, max, step, value, unit}`, `{choice: [...], value}`, `{value: true}` for a switch, each with a `label` of at most 12 characters (it shares the slider with the value). Two to five, each changing something a person would want to change.
- `render` is pure: no `Date`, no network. `now` is the time in ms, `time` is `{hour, minute, weekday, day, month}` where the user lives, Monday is 0.

### Several inputs

A tile that takes more than one source names each in `needs`, and `render` gets it as `data.<name>`; `sample` holds an object under every name:

```js
source({ needs: {
  power: { app: "battery" },
  gpu: { shell: "nvidia-smi --query-gpu=utilization.gpu --format=csv,noheader,nounits", every: "30s" },
  rate: { url: "https://api.example.com/usd", every: "1h", read: answer => ({ usd: answer.rates.usd }) },
  steps: { app: "steps", optional: true },
} });
```

- Each input is exactly one of `app` (one reading), `shell` and `url`, with its own `every` and `read`. `needs` stands alone in `source`, with at most 8 inputs.
- A line or an address that fails stops only its own input: `data.gpu` keeps its last values with `failed: true`, or is `{ failed: true }` when there were none. A line the user has not allowed is the same. Draw the rest and a quiet mark in its place. The user is asked about every line apart, so take one line when one prints it all.
- An `app` input may come from another device of the user: steps of the phone stand beside a shell line of the computer. A tile with an act of `friends: true` takes the readings of the device that draws it only, since its `data` goes to the room.
- The user picks the device of an `app` input in the tile's settings, under its `label`. With `from: "many"` they pick several and `data.<name>` is a list of rows, each with the device's `name` and `kind`. Do not make a knob for it.
- Headphones and mice: `power: { app: "battery", from: "many", accessories: true }` lets the user add them to the list too. Their rows come beside the devices with `kind` `headphones`, `mouse` and the like, and `stale: true` when one is not connected: dim it, its `level` is the last one known. None is there until the user adds it, and a tile with an act of `friends: true` gets none.
- The tile is not drawn until every input came or failed. An `optional` reading the device does not have is `undefined` and holds nothing back.

### Inputs of a program with `api: 2`

Only a development build of Fresence runs `api: 2` so far, so leave it out unless the user asks for it. In such a program an address may use settings, and the age of an input stands apart from its value:

```js
// tile.js
tile({
  api: 2,
  settings: { nick: { type: "text", label: "Nick", value: "anna" } },
  sample: { rating: { now: 1500 } },
  render({ data, inputs }) {
    const { stale, failed } = inputs.rating;
    return [text(data.rating?.now ?? "-", 16, 16, 24, { fill: stale || failed ? "onSurfaceVariant" : "onSurface" })];
  },
});
// source.js
source({ needs: {
  rating: { url: s => `https://api.example.com/${encodeURIComponent(s.nick)}`, uses: ["nick"], every: "1h", read: answer => ({ now: answer.rating }) },
} });
```

- `url` and `headers` are a value or a function of the settings. The function gets only the settings named in `uses`, each of them declared in `settings` of `tile.js`. An input whose setting has no value is not asked and counts as failed. The scheme and the host have to be the same for every value of a setting.
- A setting of type `key` has no `value` in the program, goes to one input only, and is masked in the answer.
- A `shell` line is about one computer, the one the tile was put on, and no other runs it: the GPU, the disk, a local file. A line about the world, which prints the same everywhere, takes `of: "any"`: every computer where the user approved it may run it.
- `data.<name>` is what `read` gave at the last good read, also after a failure and past its time. It is `undefined` when the input was never read: nothing came yet, or the user has not allowed the line. There is no `data.<name>.failed`.
- `inputs.<name>` is there for every input: `{ at, stale, failed }`. `at` is the time of the last good read of an address or a line, absent before the first and for an `app` input. `stale: true` means the value is older than three times its `every`, at least 30 minutes: dim it. `failed` is absent, or `{ at, since, status }` of a failure later than that read; `since` is the first failure in a row and `status` is 0 when there was no answer.
- A tile with an act of `friends: true` gets `{ stale: false }` for every input on all devices, the user's too, so name every input in `sample`.
- The check draws the tile without each address and line (`without rating`) and with an old value and a failure (`rating is old`).

### Records of a program with `api: 2`

What the user does again and again (a glass, a weight, an expense) is a record: the app keeps every one with its time and lets the user correct it. Do not count it in `state`.

```js
// tile.js
tile({
  api: 2,
  record: { ml: { type: "number", label: "Volume", unit: "ml", value: 250 } },
  settings: { goal: { type: "number", label: "Goal", min: 500, max: 5000, step: 250, value: 2000, unit: "ml" } },
  on: { drink: { label: "+ glass", add: () => ({}) } },
  sample: { records: [{ ml: 250 }, { ml: 500 }] },
  states: { "Empty": { records: [] }, "Goal": { records: [{ ml: 2000 }] } },
  render({ today, settings, w, h }) {
    const c = tones("blue"), ml = sum(today, "ml");
    return { plate: c.plate, tap: "drink", nodes: [
      liquid(h - h * clamp(ml / settings.goal), { id: "water", fill: c.mid }),
      text(ml, 16, 44, fit(String(ml), w - 32, 28, "hero"), { id: "ml", face: "hero", fill: c.ink }),
    ] };
  },
});
```

- `record` has at most 4 fields of `number`, `text`, `date`, `time`, `choice` or `place`. `render` gets `records`, each with its fields, `id` and `at`, and `today`, those of the current day.
- `add(t, value)` stands in an act in place of `run` and returns the fields of one new record; a field left out takes its `value` of `record`. `t` has `settings` without those of type `key`, `knobs`, `records`, `today` and `now`; `value` is that of the tap, 500 for `tap: ["drink", 500]`.
- A button with one usual amount declares it as `value` on the field and returns no value from `add`, so the user can change it. An amount an act returns itself stays.
- `ask: "ml"` beside `add` names one field: the app asks the user for it after the tap. Draw no input of your own.

### Facts in a program with `api: 2`

`facts` says what the tile tells, apart from how it looks. A friend can put the tile on their own screen in their own style, and that style is drawn from the facts:

```js
facts: {
  rating: { type: "number", label: "Rating", of: "chess", value: t => t.data.chess?.rating },
  week: { type: "number", label: "This week", signed: true, of: "chess", value: t => t.data.chess?.week },
},
```

- A fact says what the cell already says, never more.
- Always write `facts`, the main one first. `facts: {}` is right for a tile that is only a picture.
- `type` is `number`, `text`, `date`, `time`, `choice` or `place`. A date is `{ year, month, day }`, a time the minutes since midnight, a place `{ name, lat, lon }`. A `choice` has `choices` as in a setting, and `value` gives one of them.
- `label` is what a person reads. A `number` may have `unit`, `min`, `max` and `signed: true` for one shown with its plus.
- `value(t)` gets the `t` of `render`, at `now` and at each of `moments`. Return `undefined` when there is nothing to say.
- `of` names the input the fact is from, and its age goes along. Leave it out for a fact from records or the clock.
- At most 8 facts, a text of at most 80 characters, all of them together at most 1 KiB.
- Fields of `record` and `settings` are the user's own. Put one in a fact only when the user asked to show it, with `friends: true` in its declaration: `record: { client: { type: "text", label: "Client" }, city: { type: "text", label: "City", friends: true } }`. The check fills the others with values of its own, and for one it finds in a fact the user reads "friends will see: Client".
- The check does not see everything, such as initials or days left to a date. What tells of an own field stays out of facts too.

### Time in a program with `api: 2`

Time that runs evenly needs no new drawing:

- `progress(data.media)` is the share of the track played, 0 to 1. While it plays this is a `between` and not a number, so give it whole to a field that takes one and never calculate with it, write it as a text or pass it to `widget` as `share`. Such fields are the `share` of `outline`, `x`, `y`, `alpha`, `rotate`, `scale` and the sizes of a node, but no points of a `line`: `outline("circle", 36, 36, 56, 6, c.strong, progress(data.media), { id: "played" })`. For a bar in units write `between(from, to, startMs, endMs)` yourself.
- `elapsed(data.game)` is the running time of a game session for `text`, `""` with no game on.

What changes at a known time goes in `moments: t => [...]`, a list of times in ms, such as a sunset or the next lesson. The app draws the tile at `now` and at each of them ahead, and it changes on time with all devices of the user off.

- `t` is that of `render`. `t.nextDay` is the start of the next day of the user: name it when the tile has inputs and shows a day. Without inputs the app adds midnight itself.
- `render` takes the time from `now` and never from `Date`, or every later drawing is the same.
- At most 96 times are taken, up to 48 hours ahead. An input that grows old is a moment already.
- Friends get the later drawings early. So draw nothing private ahead: a surprise for tomorrow is on their devices today.
- A later drawing sends each changed node whole. What stays and what moves are separate nodes: the sky is one, the sun another.

### A look of a built-in tile

The user can ask to redraw a built-in tile. A look is drawn over it, and the tile keeps its kind, its devices and its settings. So far these tiles have looks: battery, computer, one value, music and video, game, chess, air, weather, text:

```js
source({ look: "battery" }); // or "computer", "measure" for one value, "media", "game", "chess", "air", "weather", "text"
```

- `render` gets `data.rows` in the order of the tile. A look of `battery` gets one to four rows `{ name, kind, level, charging, stale }`. They are computers, phones and accessories; `kind` is `laptop`, `desktop`, `phone`, `tablet`, `headphones`, `mouse` and the like, draw one you do not know as a plain device. A row with `stale: true` is off: dim it, its `level` is the last one known or `undefined`.
- A look of `computer` gets two or three rows `{ kind, load, stale }`, `kind` is `cpu`, `memory` or `disk` and `load` 0-100. The user may leave out any one of the three, so go by `kind` and never by the place in the list. With `stale: true` the computer is off and `load` is the last one known.
- A look of `measure` gets one row, `{ kind, stale }` and what that kind has: `cpu`, `memory` and `disk` `load` 0-100; `uptime` `since`; `steps` `count`, `goal` and `hours`, today by local hour; `sleep` `minutes` of last night and `past`, the nights before it; `app` `name`; `dnd` `until` or nothing; `command`, the output of the user's own line, `text`, `subtext`, `share` 0-100, `used` and `total` in bytes, `time`, `since`, `count` and `max`, of which only `count` and `max` are always there. Times are in ms: write a running one as `{since:...}` or `{until:...}`, the look is not drawn again just because time passes. The look is for the one kind its `sample` names. A tile of a date or of the time of day takes no look: make a separate tile.
- A look of `media`, `game`, `chess`, `air`, `weather` or `text` gets one row, `{ kind, stale }` and the fields. Times and lengths are in ms, a length nobody knows is 0; with `stale: true` it is the last thing known, dim it.
  - `media`: `playing`, `video`, `title`, `artist`, `album`, `player`, `length`, `position` at `positionAt`, and `recent`, up to three finished tracks `{ title, artist, ended }`, newest first. With nothing on `title` is empty: draw that too, from `recent` or without it.
  - `game`: `name`, `since`, and `today`, the sessions of the day `{ name, since, ended }`, the running one without `ended`.
  - `chess`: `user`, `mode`, `rating`, `best`, `history` and `last` `{ result, ending, color, opponent, opponentRating, moves, delta, ended, fen }`, `undefined` before the first game.
  - `air`: `aqi`, `pollutant`, `city`.
  - `weather`: `place`, `""` when not known, `hours` and `days`. `hours[0]` is now, the rest go up to 24 hours ahead, fewer when the forecast is old: `{ at, temp, feels, condition, rain, snow, wind, gust, windFrom, clouds, lowClouds, visibility }`, in °C, mm, cm, km/h, degrees, percent and km; `feels` is `undefined` when not known, `visibility` from 10 km up. `days` are the daylights `{ sunrise, sunset }` of those hours, none or up to two or three: an hour inside one is day. The look is drawn again at the start of each hour.
  - `text`: `text` and `subtext`, the user's own words, either may be empty and each up to 256 characters long. It is never stale.
- Draw every row. The check draws a battery look with 1 and 2 rows at 1x1 and 2x1, 3 at 2x2, 4 at 2x2 and 4x1, a computer look with each pair at 2x1 and all three at 3x1, a look of any other tile at every size of an own tile, and names a row whose value changes nothing. `sample` holds `rows` too, as many as the tile can have.
- `data.label` and `data.color` are the tile's own, set by the user on the tile; each is `undefined` when not set, and a change draws the look again. `label` is any text of any length: draw it where there is room, cut or shrink it with `fit`, and never drop a row for it. `color` is a colour name, `primary secondary tertiary error` with or without `Container`: use it as a fill, or as `tones(data.color.replace("Container", ""))`. The check draws the look without them and with a long label in two colours.
- `look` stands alone in `source`. Music, a shell line or an address on such a tile is a separate tile of the user's own with `needs`: say so and offer it.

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

`render` runs for every size, so branch on `one`, `rows === 1` and `cols === 4`. The tile is cut with a corner radius of about 16 units, so keep corners free. For a frame use `border(width, fill)`; a panel `d` from the edge has radius `16 - d`. Text starts 16 from the edge, nothing important is closer than 4. No text under 11. A part that carries meaning is at least 12 across; a stroke or a dot of a larger drawing may be from 3. A text's box is its size high and `measure(...)` wide: check that it ends before the next thing starts. A bubble or a panel under a text is sized to it, with at least 6 units around the text on every side.

## Nodes

Every node takes `id`, `x`, `y`, `fill`, `alpha`, `rotate` (degrees, clockwise) and `scale`; both turn around the node's `x, y`, which is the centre of a shape and the zero of a path or a group. There is no stroke style besides `outline` and `line`, and no dashes: draw short lines.

- `shape(name, x, y, size, more)`: the Material shapes `circle square slanted arch semicircle oval pill triangle arrow fan diamond clamshell pentagon gem sunny verysunny cookie4 cookie6 cookie7 cookie9 cookie12 ghostish clover4 clover8 burst softburst boom softboom flower puffy puffydiamond pixelcircle pixeltriangle bun heart`, or `lobes(n, depth)` for a shape whose lobes count something. `size` is a number or `[w, h]`.
- `rect(x, y, w, h, r)`: by its top left corner.
- `outline(name, x, y, size, width, colour, share)`: a stroke along a shape, `share` from 0 to 1.
- `path(d, x, y, {fill})`: filled SVG path data in units around `x, y`, for anything the shapes do not cover.
- `line(points, {fill, width, width2, floor})`: points as `[x, y]`; `plot(values, x, y, w, h)` makes them from numbers; a chart is `graph(values, x, y, w, h, {fill})`. `width2` is the width at the last point; with `floor` the area down to that `y` is filled instead, `fill` at the top to `fill2` at the bottom. `fill` is the colour of the stroke.
- `goo(blobs, {floor, fill, fill2, inset, blend})`: liquid blobs `[x, y, r]` that melt into each other and into the liquid below the `y` of `floor`; `fill2` is a core drawn `inset` inside.
- `liquid(level, {fill, fill2, amp, length, speed})`: the tile filled from the `y` of `level` down, with a wave; `fill2` is a second wave behind.
- `group(x, y, children, {rotate, scale})`: children around its own zero.
- `icon(name, x, y, size)`: a Material Symbol.
- `text(value, x, y, size, {face, align, base, maxW})`: `face` is `hero` for the big value, `strong` (default), `body` or `mono`; `align` is `start` (default), `center` or `end` and says what `x` is; `base` says what `y` is: `top`, `mid` or `base` (default, the baseline). One line, never wrapped; past `maxW` it is cut, so size it with `fit`.
- `title({x, y, w, size}, {label, value, note, ink})`: the house block, a small label over a big value that fits `w`.

`measure(text, size, face)` and `fit(text, room, size, face)` use the real fonts.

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
