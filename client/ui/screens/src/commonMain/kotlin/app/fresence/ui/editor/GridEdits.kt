package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.collapsedPlaces
import app.fresence.card.geometry.covers
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.cols
import app.fresence.card.tile.fits
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.rows
import app.fresence.card.tile.source
import app.fresence.card.tile.withGridPlace
import app.fresence.model.scene.ownTileRef
import fresence.content.v1.MeasureTile
import fresence.content.v1.Widget
import kotlin.math.abs
import fresence.content.v1.Place as WirePlace

fun List<Widget>.fitting(kind: GridKind): List<Widget> = filter { it.gridPlace.fitsIn(kind) }

fun List<Widget>.canPlace(place: Place, kind: GridKind, ignoring: Int? = null): Boolean =
    place.fitsIn(kind) && withIndex().none { (i, w) -> i != ignoring && w.gridPlace.overlaps(place) }

fun List<Widget>.firstFree(size: GridSize, kind: GridKind): Place? {
    for (row in 0..kind.rows - size.rows) {
        for (col in 0..GRID_COLUMNS - size.cols) {
            val place = Place(col = col, row = row, cols = size.cols, rows = size.rows)
            if (canPlace(place, kind)) return place
        }
    }
    return null
}

fun List<Widget>.isFree(col: Int, row: Int): Boolean = none { it.gridPlace.covers(col, row) }

fun List<Widget>.moved(index: Int, col: Int, row: Int, kind: GridKind): List<Widget>? {
    val place = this[index].gridPlace.copy(col = col, row = row)
    return if (canPlace(place, kind, ignoring = index)) replaced(index, place) else null
}

fun List<Widget>.swapped(index: Int, col: Int, row: Int, kind: GridKind): List<Widget>? {
    val origin = this[index].gridPlace
    val target = origin.copy(col = col, row = row)
    if (!target.fitsIn(kind)) return null
    val other = withIndex().singleOrNull { (i, w) -> i != index && w.gridPlace.overlaps(target) } ?: return null
    val size = other.value.gridPlace.size

    @Suppress("ktlint:standard:max-line-length")
    val spots = (0..kind.rows - size.rows).flatMap { r ->
        (0..GRID_COLUMNS - size.cols).map { c -> Place(col = c, row = r, cols = size.cols, rows = size.rows) }
    }
    val spot = spots
        .filter { it.overlaps(origin) && withIndex().none { (i, w) -> i != index && i != other.index && w.gridPlace.overlaps(it) } && !it.overlaps(target) }
        .minByOrNull { abs(it.col - origin.col) + abs(it.row - origin.row) }
        ?: return null
    return mapIndexed { i, w ->
        when (i) {
            index -> w.withGridPlace(target)
            other.index -> w.withGridPlace(spot)
            else -> w
        }
    }
}

fun List<Widget>.moveOrSwap(index: Int, col: Int, row: Int, kind: GridKind): List<Widget>? =
    moved(index, col, row, kind) ?: swapped(index, col, row, kind) ?: shoved(index, col, row, kind)

fun List<Widget>.shoved(index: Int, col: Int, row: Int, kind: GridKind): List<Widget>? {
    val origin = this[index].gridPlace
    val target = origin.copy(col = col, row = row)
    val pushes = pushesBack(from = target, to = origin)
    return pushes.firstNotNullOfOrNull { push -> pushedAside(index, target, kind, evict = false) { push } }
        ?: pushes.firstOrNull()?.let { push -> pushedAside(index, target, kind, evict = true) { push } }
}

private fun pushesBack(from: Place, to: Place): List<Push> {
    val dx = to.col - from.col
    val dy = to.row - from.row
    val horizontal = if (dx > 0) Push.RIGHT else Push.LEFT
    val vertical = if (dy > 0) Push.DOWN else Push.UP
    val byAxis = if (abs(dx) >= abs(dy)) listOf(dx to horizontal, dy to vertical) else listOf(dy to vertical, dx to horizontal)
    return byAxis.filter { it.first != 0 }.map { it.second }
}

fun List<Widget>.resized(index: Int, size: GridSize, kind: GridKind): List<Widget>? {
    val place = this[index].gridPlace.copy(cols = size.cols, rows = size.rows)
    return if (canPlace(place, kind, ignoring = index)) replaced(index, place) else null
}

private enum class Push { RIGHT, DOWN, LEFT, UP }

private fun List<Widget>.stretched(index: Int, grown: Place, kind: GridKind): List<Widget>? {
    val origin = this[index].gridPlace
    fun pushFor(other: Place): Push = buildMap {
        if (other.col >= origin.col + origin.cols) put(Push.RIGHT, grown.col + grown.cols - other.col)
        if (other.row >= origin.row + origin.rows) put(Push.DOWN, grown.row + grown.rows - other.row)
        if (other.col + other.cols <= origin.col) put(Push.LEFT, other.col + other.cols - grown.col)
        if (other.row + other.rows <= origin.row) put(Push.UP, other.row + other.rows - grown.row)
    }.minBy { it.value }.key
    return pushedAside(index, grown, kind, evict = true, ::pushFor)
}

private fun List<Widget>.pushedAside(index: Int, place: Place, kind: GridKind, evict: Boolean, pushFor: (Place) -> Push): List<Widget>? {
    if (!place.fitsIn(kind)) return null
    val places = mapTo(mutableListOf()) { it.gridPlace }
    places[index] = place
    val evicted = mutableSetOf<Int>()
    val movers = ArrayDeque(listOf<Pair<Int, Push?>>(index to null))
    while (movers.isNotEmpty()) {
        val (mover, push) = movers.removeFirst()
        if (mover in evicted) continue
        for (j in places.indices) {
            if (j == index || j == mover || j in evicted || !places[j].overlaps(places[mover])) continue
            val direction = push ?: pushFor(places[j])
            val shifted = places[j].pushedPast(places[mover], direction)
            when {
                shifted.fitsIn(kind) -> {
                    places[j] = shifted
                    movers.addLast(j to direction)
                }
                evict -> evicted += j
                else -> return null
            }
        }
    }
    for (j in evicted.sortedWith(compareBy({ this[it].gridPlace.row }, { this[it].gridPlace.col }))) {
        evicted -= j
        places[j] = places.nearestFree(j, this[j].gridPlace, evicted, kind) ?: return null
    }
    return mapIndexed { i, w -> w.withGridPlace(places[i]) }
}

enum class TileEdge { LEFT, TOP, RIGHT, BOTTOM }

fun TileEdge.cellRange(place: Place, kind: GridKind): IntRange = when (this) {
    TileEdge.LEFT -> 0..place.col + place.cols - 1
    TileEdge.TOP -> 0..place.row + place.rows - 1
    TileEdge.RIGHT -> place.col until GRID_COLUMNS
    TileEdge.BOTTOM -> place.row until kind.rows
}

fun List<Widget>.canStretch(index: Int, edge: TileEdge, kind: GridKind): Boolean =
    edge.cellRange(this[index].gridPlace, kind).any { stretchedEdge(index, edge, it, kind) != this || pushedOut(index, edge, it, kind) != null }

fun List<Widget>.stretchedEdge(index: Int, edge: TileEdge, line: Int, kind: GridKind): List<Widget> {
    val place = this[index].gridPlace
    val right = place.col + place.cols - 1
    val bottom = place.row + place.rows - 1
    val largestFirst = when (edge) {
        TileEdge.LEFT -> (line.coerceIn(0, right)..right).map { place.copy(col = it, cols = right - it + 1) }
        TileEdge.TOP -> (line.coerceIn(0, bottom)..bottom).map { place.copy(row = it, rows = bottom - it + 1) }
        TileEdge.RIGHT -> (line.coerceIn(place.col, GRID_COLUMNS - 1) downTo place.col).map { place.copy(cols = it - place.col + 1) }
        TileEdge.BOTTOM -> (line.coerceIn(place.row, kind.rows - 1) downTo place.row).map { place.copy(rows = it - place.row + 1) }
    }
    return largestFirst.filter { this[index].fits(it.size) }
        .firstNotNullOfOrNull { stretched(index, it, kind) ?: squeezed(index, it, edge.push, kind) } ?: this
}

fun List<Widget>.pushedOut(index: Int, edge: TileEdge, line: Int, kind: GridKind): List<Widget>? {
    val place = this[index].gridPlace
    val grown = when (edge) {
        TileEdge.LEFT -> line.coerceIn(0, place.col).let { place.copy(col = it, cols = place.col + place.cols - it) }
        TileEdge.TOP -> line.coerceIn(0, place.row).let { place.copy(row = it, rows = place.row + place.rows - it) }
        TileEdge.RIGHT -> place.copy(cols = line.coerceIn(place.col + place.cols - 1, GRID_COLUMNS - 1) - place.col + 1)
        TileEdge.BOTTOM -> place.copy(rows = line.coerceIn(place.row + place.rows - 1, kind.rows - 1) - place.row + 1)
    }
    if (!this[index].fits(grown.size)) return null
    return squeezed(index, grown, edge.push, kind, pushOut = true)?.takeIf { it.any { w -> !w.gridPlace.fitsIn(kind) } }
}

fun List<Widget>.withoutPushedOut(kind: GridKind): List<Widget> = filter { it.gridPlace.fitsIn(kind) }

private val TileEdge.push get() = when (this) {
    TileEdge.LEFT -> Push.LEFT
    TileEdge.TOP -> Push.UP
    TileEdge.RIGHT -> Push.RIGHT
    TileEdge.BOTTOM -> Push.DOWN
}

private fun List<Widget>.squeezed(index: Int, grown: Place, push: Push, kind: GridKind, pushOut: Boolean = false): List<Widget>? {
    if (!grown.fitsIn(kind)) return null
    val places = mapTo(mutableListOf()) { it.gridPlace }
    places[index] = grown
    val movers = ArrayDeque(listOf(index))
    while (movers.isNotEmpty()) {
        val mover = movers.removeFirst()
        for (j in places.indices) {
            if (j == index || j == mover || !places[j].overlaps(places[mover])) continue
            places[j].cutBy(places[mover], push)?.takeIf { this[j].fits(it.size) }?.let {
                places[j] = it
                continue
            }
            val pushed = places[j].pushedPast(places[mover], push)
            places[j] = when {
                pushed.fitsIn(kind) -> pushed.also { movers.addLast(j) }
                pushOut -> places[j].cutBefore(places[mover], push).behindWall(push, kind)
                else -> return null
            }
        }
    }
    return mapIndexed { i, w -> w.withGridPlace(places[i]) }
}

private fun Place.cutBefore(cutter: Place, push: Push): Place {
    val shrunk = when (push) {
        Push.RIGHT -> cutter.copy(cols = cutter.cols - 1)
        Push.DOWN -> cutter.copy(rows = cutter.rows - 1)
        Push.LEFT -> cutter.copy(col = cutter.col + 1, cols = cutter.cols - 1)
        Push.UP -> cutter.copy(row = cutter.row + 1, rows = cutter.rows - 1)
    }
    return if (shrunk.cols < 1 || shrunk.rows < 1) this else cutBy(shrunk, push) ?: this
}

private fun Place.behindWall(push: Push, kind: GridKind): Place = when (push) {
    Push.RIGHT -> copy(col = GRID_COLUMNS)
    Push.DOWN -> copy(row = kind.rows)
    Push.LEFT -> copy(col = -cols)
    Push.UP -> copy(row = -rows)
}

private fun Place.cutBy(cutter: Place, push: Push): Place? = when (push) {
    Push.RIGHT -> copy(col = cutter.col + cutter.cols, cols = col + cols - cutter.col - cutter.cols)
    Push.DOWN -> copy(row = cutter.row + cutter.rows, rows = row + rows - cutter.row - cutter.rows)
    Push.LEFT -> copy(cols = cutter.col - col)
    Push.UP -> copy(rows = cutter.row - row)
}.takeIf { it.cols >= 1 && it.rows >= 1 }

private fun Place.pushedPast(pusher: Place, push: Push): Place = when (push) {
    Push.RIGHT -> copy(col = pusher.col + pusher.cols)
    Push.DOWN -> copy(row = pusher.row + pusher.rows)
    Push.LEFT -> copy(col = pusher.col - cols)
    Push.UP -> copy(row = pusher.row - rows)
}

private fun List<Place>.nearestFree(index: Int, from: Place, absent: Set<Int>, kind: GridKind): Place? =
    (0..kind.rows - from.rows).flatMap { row -> (0..GRID_COLUMNS - from.cols).map { col -> from.copy(col = col, row = row) } }
        .filter { spot -> indices.none { it != index && it !in absent && this[it].overlaps(spot) } }
        .minByOrNull { abs(it.col - from.col) + abs(it.row - from.row) }

fun List<Widget>.placeFor(size: GridSize, kind: GridKind, at: Pair<Int, Int>? = null): Place? {
    if (at != null) {
        val col = at.first.coerceAtMost(GRID_COLUMNS - size.cols)
        val row = at.second.coerceAtMost(kind.rows - size.rows)
        Place(col = col, row = row, cols = size.cols, rows = size.rows).takeIf { canPlace(it, kind) }?.let { return it }
    }
    return firstFree(size, kind)
}

class Placement(val place: Place, val widgets: List<Widget>)

fun List<Widget>.placementAt(size: GridSize, kind: GridKind, at: Pair<Int, Int>): Placement? {
    val place = clampedAt(size, kind, at)
    return place.takeIf { canPlace(it, kind) }?.let { Placement(it, this) }
}

fun List<Widget>.placementByPushing(size: GridSize, kind: GridKind, at: Pair<Int, Int>): Placement? {
    if (!isFree(at.first, at.second)) return null
    val place = clampedAt(size, kind, at)
    val probe = Widget(place = WirePlace(col = at.first, row = at.second, cols = 1, rows = 1), measure = MeasureTile())
    val pushed = (this + probe).stretched(this.size, place, kind) ?: return null
    return Placement(place, pushed.dropLast(1))
}

fun List<Widget>.placementByMakingRoom(size: GridSize, kind: GridKind, at: Pair<Int, Int>): Placement? {
    val place = clampedAt(size, kind, at)
    if (!place.fitsIn(kind)) return null
    val covered = indices.filter { this[it].gridPlace.overlaps(place) }
    val probe = Widget(place = WirePlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows), measure = MeasureTile())
    var taken = filterIndexed { i, _ -> i !in covered } + probe
    val moved = mutableMapOf<Int, Place>()
    for (i in covered.sortedByDescending { this[it].gridPlace.let { p -> p.cols * p.rows } }) {
        val spot = taken.nearestFree(this[i].gridPlace, kind) ?: return null
        moved[i] = spot
        taken = taken + this[i].withGridPlace(spot)
    }
    return Placement(place, mapIndexed { i, w -> moved[i]?.let(w::withGridPlace) ?: w })
}

fun GridKind.pushOutEdge(): TileEdge = if (rows > 1) TileEdge.BOTTOM else TileEdge.RIGHT

fun List<Widget>.placementByPushingOut(size: GridSize, kind: GridKind, at: Pair<Int, Int>): Placement? {
    val place = clampedAt(size, kind, at)
    if (!place.fitsIn(kind)) return null
    val push = if (kind.pushOutEdge() == TileEdge.BOTTOM) Push.DOWN else Push.RIGHT
    return Placement(place, map { if (it.gridPlace.overlaps(place)) it.withGridPlace(it.gridPlace.behindWall(push, kind)) else it })
}

private fun List<Widget>.nearestFree(from: Place, kind: GridKind): Place? =
    (0..kind.rows - from.rows).flatMap { row -> (0..GRID_COLUMNS - from.cols).map { col -> from.copy(col = col, row = row) } }
        .filter { canPlace(it, kind) }
        .minByOrNull { abs(it.col - from.col) + abs(it.row - from.row) }

fun List<Widget>.placementFree(size: GridSize, kind: GridKind): Placement? = firstFree(size, kind)?.let { Placement(it, this) }

private fun clampedAt(size: GridSize, kind: GridKind, at: Pair<Int, Int>): Place =
    Place(col = at.first.coerceAtMost(GRID_COLUMNS - size.cols), row = at.second.coerceAtMost(kind.rows - size.rows), cols = size.cols, rows = size.rows)

class CarryResult(val source: List<Widget>, val target: List<Widget>, val displaced: List<Widget>)

fun List<Widget>.carriedAcross(index: Int, into: List<Widget>, place: Place, from: GridKind, to: GridKind): CarryResult? {
    if (!place.fitsIn(to)) return null
    val (displaced, kept) = into.partition { it.gridPlace.overlaps(place) }
    var source = removed(index)
    for (widget in displaced) {
        val spot = source.placeFor(widget.gridPlace.size, from) ?: return null
        source = source + widget.withGridPlace(spot)
    }
    return CarryResult(source, kept + this[index].withGridPlace(place), displaced)
}

fun List<Widget>.removed(index: Int): List<Widget> = filterIndexed { i, _ -> i != index }

fun List<Widget>.fittedInto(kind: GridKind): List<Widget> =
    filter { it.place != null }.fold(emptyList()) { kept, w -> if (kept.canPlace(w.gridPlace, kind)) kept + w else kept }

fun List<Widget>.collapsed(kind: GridKind, room: List<Place>): List<Widget> {
    val places = map { it.gridPlace }
    val packed = places.collapsedPlaces(kind, room)
    return if (packed == places) this else mapIndexed { i, w -> if (w.gridPlace == packed[i]) w else w.withGridPlace(packed[i]) }
}

fun List<Widget>.height(): Int = maxOfOrNull { it.gridPlace.row + it.gridPlace.rows } ?: 0

private fun List<Widget>.replaced(index: Int, place: Place): List<Widget> = mapIndexed { i, w -> if (i == index) w.withGridPlace(place) else w }

/** A tile without an id takes the one the same tile had in `known`, else a new one. */
fun fresence.content.v1.Layout.withTileIds(known: fresence.content.v1.Layout? = null): fresence.content.v1.Layout {
    val seen = HashSet<String>()
    val own = (row + detail).mapTo(HashSet()) { it.id }
    fun List<Widget>.unique(before: List<Widget>) = map { tile ->
        if (tile.id.isNotEmpty() && seen.add(tile.id)) return@map tile
        val id = before.firstOrNull { it.id !in own && it.id !in seen && it.isSameTileAs(tile) }?.id ?: newTileId()
        tile.copy(id = id.also(seen::add))
    }
    return if ((row + detail).let { all -> all.none { it.id.isEmpty() } && all.distinctBy { it.id }.size == all.size }) {
        this
    } else {
        copy(row = row.unique(known?.row.orEmpty()), detail = detail.unique(known?.detail.orEmpty()))
    }
}

private fun Widget.isSameTileAs(other: Widget): Boolean =
    place == other.place && kind == other.kind && source == other.source && ownTileRef?.element == other.ownTileRef?.element
