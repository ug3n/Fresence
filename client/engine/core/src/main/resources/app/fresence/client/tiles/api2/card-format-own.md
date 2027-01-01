# How a card is made

A card is what friends see of the user in the app: a name, a strip of tiles that is always visible, and a grid of tiles that opens under it. The user asked for a card where every tile is yours: there are no built-in tiles on it.

- `row`: 4 columns, 1 row. Always visible.
- `detail`: 4 columns, up to 4 rows. Opens by a tap. Rows are filled from the top without holes.
- A cell is 72 units, a gap 8. Tiles do not overlap. `col` and `row` are the left top cell of a tile, `cols` and `rows` its size.

## Your own tiles

You write each with `tile_put`: read `tile_guide` first. 4 to 7 of them on a card. What the app knows (music, weather, steps, sleep, battery) a tile reads through `needs` of its source, and at least two tiles do, so the card lives by itself.
