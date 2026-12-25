package app.fresence.card.geometry

enum class GridKind(val rows: Int) { ROW(1), DETAIL(4) }

const val GRID_COLUMNS = 4

data class GridSize(val cols: Int, val rows: Int)

val Place.size: GridSize get() = GridSize(cols, rows)

enum class SpanLayout { CELL, WIDE, SQUARE, LONG }

fun spanLayout(cols: Int, rows: Int): SpanLayout = when {
    cols >= LONG_MIN_COLS && rows == 1 -> SpanLayout.LONG
    cols >= TALL_MIN_SIDE && rows >= TALL_MIN_SIDE -> SpanLayout.SQUARE
    cols >= TALL_MIN_SIDE -> SpanLayout.WIDE
    else -> SpanLayout.CELL
}

private const val LONG_MIN_COLS = 4

private const val TALL_MIN_SIDE = 2

fun Place.fitsIn(kind: GridKind): Boolean = col >= 0 && row >= 0 && cols >= 1 && rows >= 1 && cols <= GRID_COLUMNS - col && rows <= kind.rows - row

fun Place.overlaps(other: Place): Boolean = col < other.col + other.cols && other.col < col + cols && row < other.row + other.rows && other.row < row + rows

fun Place.covers(col: Int, row: Int): Boolean = col in this.col until this.col + cols && row in this.row until this.row + rows

fun List<Place>.collapsedPlaces(kind: GridKind, room: List<Place>): List<Place> {
    val places = toMutableList()
    do {
        var moved = false
        for (i in places.indices.sortedWith(compareBy({ places[it].row }, { places[it].col }))) {
            while (true) {
                val place = places[i]
                places[i] = place.collapsedStep(kind).takeIf { places.isFreeFor(it, kind, i) && room.coversAll(it) } ?: break
                moved = true
            }
        }
    } while (moved)
    return places
}

private fun Place.collapsedStep(kind: GridKind): Place = if (kind.rows == 1) copy(col = col - 1) else copy(row = row - 1)

private fun List<Place>.isFreeFor(place: Place, kind: GridKind, index: Int): Boolean =
    place.fitsIn(kind) && indices.none { it != index && this[it].overlaps(place) }

private fun List<Place>.coversAll(place: Place): Boolean =
    (place.col until place.col + place.cols).all { c -> (place.row until place.row + place.rows).all { r -> any { it.covers(c, r) } } }
