### `drawn@1`

A page of a sketchbook: warm paper, watercolour, pen and handwriting. `style: "drawn@1"` in `tile({ ... })`, and `render` returns `drawn(t, { layout, ... })`. It draws all five sizes, paper and ink follow light and dark. Write `look: "own"` in the tile.

| `layout` | Takes | Shows |
|---|---|---|
| `number` | `value`, `unit`, `label`, `foot` | one value in drawn figures over washes of paint; 1x1 has no `foot` |
| `list` | `label`, `rows`: `[[name, value], ...]` | up to 4 short rows, the first one counts most; no rows is a lone boat |
| `hour` | `phase` `"before"`, `"now"` or `"after"`, `lead`, `left`, `start`, `share` 0-1, `place`, `label` | the golden hour over a river town: the sun sets with `share`, `before` is a sketch, `after` is a night that shows `start`. `lead` stands over `left` before the start, otherwise `label` does |

Write `lead` as a whole phrase ("until golden hour"): the small sizes have no room for `label` beside it. Words are the user's language, in Latin or Cyrillic letters, and short: a value up to 6 characters, a name or a label up to 14. Neighbour tiles of a card take different layouts, and one layout stands at most twice among five tiles.

```js
tile({ name: "Cups", style: "drawn@1", look: "own", sample: { cups: 5 }, render: t => drawn(t, { layout: "number", value: t.data.cups, unit: "cups", label: "Today" }) });
```
