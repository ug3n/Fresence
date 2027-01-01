# How a card is made

A card is what friends see of the user in the app: a name, a strip of tiles that is always visible, and a grid of tiles that opens under it. You lay it out from built-in tiles and from tiles you write yourself.

- `row`: 4 columns, 1 row. Always visible.
- `detail`: 4 columns, up to 4 rows. Opens by a tap. Rows are filled from the top without holes.
- A cell is 72 units, a gap 8. Tiles do not overlap. `col` and `row` are the left top cell of a tile, `cols` and `rows` its size.

## Built-in tiles

They draw themselves from what the app knows about the user, in the colours of the viewer's theme. You choose the form, the size and the fill. `color` is the plate: without it the tile is quiet and neutral, `primary_container`, `secondary_container` and `tertiary_container` are soft fills, `primary`, `secondary` and `tertiary` are strong ones.

{kinds}

## Your own tiles

What no built-in tile says you write with `tile_put`: read `tile_guide` first. For a card:

- Give the tile a short id of your own and place it with `kind: "own"` and that `id`.
- It is made for one size, the cells it takes on this card. Pass it as `size`. Skip everything `tile_guide` says about the other sizes: no branches on `one`, `rows` or `cols`, compose for exactly this rectangle.
- 2 to 4 of them on a card.

## Order of work

When the wish is about the card on show, call `card_look` first.

1. A new card: `tile_put` for the main tile only, then `plan_put` with the whole layout. The user reads the plan on the card, inside the cells, so `phrase` and `source` are a few words each. It answers with the plan as they left it: make no struck tile, do what they added.
2. `tile_put` for each of your other tiles.
3. `card_put` with the whole layout. It answers with problems and a picture of the whole card.
4. Fix what is wrong and call `card_put` again. When the card is good, stop and say in one line what it is.

A change of a card that is there takes no `plan_put`.
