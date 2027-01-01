# How a card is made

A card is what friends see of the user in the app: a name, a strip of tiles that is always visible, and a grid of tiles that opens under it. You lay it out from built-in tiles and from tiles you write yourself.

- `row`: 4 columns, 1 row. Always visible.
- `detail`: 4 columns, up to 4 rows. Opens by a tap. Rows are filled from the top without holes.
- A cell is 72 units, a gap 8. Tiles do not overlap. `col` and `row` are the left top cell of a tile, `cols` and `rows` its size.

## Built-in tiles

They draw themselves from what the app knows about the user, in the colours of the viewer's theme. You choose the form, the size and the fill. `color` is the plate: without it the tile is quiet and neutral, `primary_container`, `secondary_container` and `tertiary_container` are soft fills, `primary`, `secondary` and `tertiary` are strong ones.

{kinds}

## Your own tiles

What no built-in tile says you write with `tile_put`: read `tile_guide` first. 2 to 4 of them on a card. They say what no built-in tile says: no second clock, weather or player. Built-in tiles stay neutral beside them, at most one gets a soft fill.
