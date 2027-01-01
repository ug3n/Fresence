### `glass@1`

Liquid glass over a sky: a horizon, thin clean type, and clear pieces of glass that bend what is behind them. `style: "glass@1"` in `tile({ ... })`, and `render` returns `glass(t, { layout, ... })`. It draws all five sizes, its colours are the same in light and dark. Write `look: "own"` in the tile.

| `layout` | Takes | Shows |
|---|---|---|
| `number` | `value`, `unit`, `label`, `foot`, `share` 0-1, `sky` | one large value, a glass on the sun's course; `share` puts a light in the glass that far along it |
| `list` | `label`, `rows`: `[[name, value], ...]`, `sky` | up to 4 rows on panes of glass, the first one counts most; no rows is an empty pane |
| `hour` | `phase` `"before"`, `"now"` or `"after"`, `start`, `end`, `left`, `lead`, `share` 0-1, `place`, `label`, `short` | the golden hour: the glass is the hour, the sun comes to it and goes through it, `after` is a night that shows `start`. Before the start `label` and `lead` head `left` ("gold hour" "in"). `short` is the one word of a 1x1 ("tomorrow") |

`sky` is the time of day behind: `"day"`, `"dusk"` or `"night"`.

Words are the user's language, in Latin or Cyrillic letters, and short: a value up to 6 characters, a name or a label up to 16. Neighbour tiles of a card take different layouts, and one layout stands at most twice among five tiles.

```js
tile({ name: "Cups", style: "glass@1", look: "own", sample: { cups: 5 }, render: t => glass(t, { layout: "number", value: t.data.cups, unit: "cups", label: "Today" }) });
```
