### `manga@1`

A manga page drawn with a pen: ink of changing pressure on paper, hatching for shade, ragged panels, balloons, letters drawn stroke by stroke, one gold. `style: "manga@1"` in `tile({ ... })`, and `render` returns `manga(t, { layout, ... })`. It draws all five sizes, its colours are the same in light and dark. Write `look: "own"` in the tile.

| `layout` | Takes | Shows |
|---|---|---|
| `number` | `value`, `unit`, `label`, `foot` | one value shouting out of a burst |
| `list` | `label`, `rows`: `[[name, value], ...]` | up to 4 short rows, the first one counts most; no rows is a silent balloon |
| `hour` | `phase` `"before"`, `"now"` or `"after"`, `lead`, `left`, `start`, `share` 0-1, `place`, `label`, `sound` | the golden hour in two panels, an eye and a photographer over a town: the sun sets with `share`, `after` is a night with the eye shut that shows `start`. `lead` is said over `left` before the start ("in"), otherwise `label` is said there. `sound` is the word of the shutter in the user's language ("click!"), drawn `now` |

Words are the user's language, in Latin or Cyrillic letters, and short: a value up to 6 characters, a name or a label up to 14. Neighbour tiles of a card take different layouts, and one layout stands at most twice among five tiles.

```js
tile({ name: "Cups", style: "manga@1", look: "own", sample: { cups: 5 }, render: t => manga(t, { layout: "number", value: t.data.cups, unit: "cups", label: "Today" }) });
```

A scene of your own is drawn with the same pen: `ink(c, seed, p => { ... })` inside `canvas()`. The same seed draws the same strokes. Points are a flat list `[x, y, x, y, ...]`, what comes later lies on top, and a shape is paper first (`patch`, `blob`), then its lines and its hatching. `"#14110f"` is the ink, `"#f6f0e2"` the paper, `"#ffb01f"` the gold, which only the one important thing gets.

- `p.line(points, { width, press, paint })`: a stroke, curved through 3 points or more. `press` is `"pen"`, `"flick"` (thins out to its end), `"swell"` (thin at both ends) or `"letter"` (even). `p.edges(points, { closed, over, width })`: straight sides, `over` past each corner. `p.ring(cx, cy, rx, ry, { width })`.
- `p.patch(points, paint)`: a fill with corners. `p.blob(points, paint)`: a round one. `p.leaf(there, back, paint)`: two curves that meet in points, for a lock of hair, a petal, an eyelid.
- `p.hatch(points, { angle, gap, width, cross })`: shade inside corners. `p.swash(x0, y0, x1, y1, thick)`: a dry gold brush under a word.
- `p.panel(points, () => { ... })`: a frame, what is drawn inside is cut by it. Two panels with a slanted gap of 5 make a page. `p.box(x, y, w, h)`: a caption box. `p.note(words, x, y, height, room, { align, up, lines })`: the same with words in it.
- `p.balloon(cx, cy, rx, ry, tailX, tailY)`, `p.burst(cx, cy, rx, ry, { spikes })`, `p.focus(cx, cy, rx, ry, [left, top, right, bottom], { step, width })`: lines from the edges to what matters.
- `p.say(words, x, middle, height, room, { lines, high, align, weight })`: letters of this height, smaller, on more lines or shortened when the room is small. `p.word(word, x, foot, height, { align, room, weight, halo, tilt })`: one line, a sound word with `weight: 0.2, halo: 3, tilt: -7`. A word with a letter the pen does not know is written in the font of the pack.

```js
render: t => ({ plate: "#f6f0e2", nodes: [canvas(0, 0, t.w, t.h, c => ink(c, 5, p => {
  p.panel([5, 5, t.w - 5, 5, t.w - 5, t.h - 5, 5, t.h - 5], () => {
    p.focus(t.w / 2, t.h / 2, t.w * 0.3, t.h * 0.3, [5, 5, t.w - 5, t.h - 5]);
    p.blob([t.w / 2 - 14, t.h / 2, t.w / 2, t.h / 2 - 14, t.w / 2 + 14, t.h / 2, t.w / 2, t.h / 2 + 14], "#ffb01f");
    p.ring(t.w / 2, t.h / 2, 14, 14);
  });
  p.word("bam!", 12, t.h - 12, 14, { weight: 0.2, halo: 2, tilt: -7 });
}), { id: "scene" })] })
```
