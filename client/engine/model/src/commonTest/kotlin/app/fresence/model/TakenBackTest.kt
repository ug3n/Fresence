package app.fresence.model

import app.fresence.protocol.CARD_DETAIL_GRID_ROWS
import app.fresence.protocol.CARD_GRID_COLS
import app.fresence.protocol.CARD_ROW_GRID_ROWS
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEEDS = 4_000

class TakenBackTest {
    private fun tile(id: String, col: Int, cols: Int = 1, label: String = "") =
        Widget(id = id, label = label, place = Place(col = col, row = 0, cols = cols, rows = 1))

    private fun scene(id: String, device: String) = tile(id, 0).copy(scene = SceneTile(ref = ElementRef(element = id, device = device.encodeUtf8())))

    @Test
    fun undoOfAStretchKeepsATileChangedAndAddedSince() {
        val before = Layout(row = listOf(tile("a", 0), tile("b", 1), tile("c", 2)))
        val after = Layout(row = listOf(tile("a", 0, cols = 2), tile("c", 2)))
        val current = Layout(row = listOf(tile("a", 0, cols = 2), tile("c", 2, label = "since"), tile("d", 3)))
        assertEquals(
            Layout(row = listOf(tile("a", 0), tile("b", 1), tile("c", 2, label = "since"), tile("d", 3))),
            takenBack(before, after, current),
        )
    }

    @Test
    fun aReturningTileWhoseCellIsTakenGoesToTheFirstFreeOne() {
        val before = Layout(row = listOf(tile("a", 1)))
        val current = Layout(row = listOf(tile("b", 1)))
        assertEquals(listOf(tile("a", 0), tile("b", 1)), takenBack(before, Layout(), current).row)
    }

    @Test
    fun aReturningTileWithNoRoomStaysOut() {
        val before = Layout(row = listOf(tile("a", 0)))
        val full = Layout(row = (0 until CARD_ROW_GRID_ROWS).map { row -> tile("f$row", 0, CARD_GRID_COLS).at(0, row) })
        assertEquals(full, takenBack(before, Layout(), full))
    }

    @Test
    fun aDeviceReboundSinceIsNoEditAndStays() {
        val before = Layout(row = listOf(scene("a", "old")))
        val after = Layout(row = listOf(scene("a", "old").at(1, 0)))
        val current = Layout(row = listOf(scene("a", "new").at(1, 0)))
        assertEquals(listOf(scene("a", "new")), takenBack(before, after, current).row)
        assertEquals(emptyList(), takenBack(Layout(), after, current).row)
    }

    @Test
    fun randomEditsSinceTheActionAreKept() {
        for (seed in 0 until SEEDS) Run(seed).check()
    }
}

private fun Widget.at(col: Int, row: Int) = copy(place = (place ?: Place()).copy(col = col, row = row))

private data class Spot(val detail: Boolean, val widget: Widget) {
    val slot get() = detail to widget.place
    val look get() = widget.copy(place = null)
}

private fun Layout.spots(): Map<String, Spot> = (row.map { Spot(false, it) } + detail.map { Spot(true, it) }).associateBy { it.widget.id }

private fun rows(detail: Boolean) = if (detail) CARD_DETAIL_GRID_ROWS else CARD_ROW_GRID_ROWS

private fun Layout.grid(detail: Boolean) = if (detail) this.detail else row

private fun Layout.with(detail: Boolean, widgets: List<Widget>) = if (detail) copy(detail = widgets) else copy(row = widgets)

private fun Place.overlaps(other: Place) = col < other.col + other.cols && other.col < col + cols && row < other.row + other.rows && other.row < row + rows

private fun List<Widget>.free(detail: Boolean, place: Place) = place.col + place.cols <= CARD_GRID_COLS &&
    place.row + place.rows <= rows(detail) && none { it.place!!.overlaps(place) }

private fun List<Widget>.freeSpots(detail: Boolean, size: Place): List<Place> = (0 until rows(detail)).flatMap { row ->
    (0 until CARD_GRID_COLS).map { size.copy(col = it, row = row) }
}.filter { free(detail, it) }

private class Run(private val seed: Int) {
    private val random = Random(seed)
    private val steps = mutableListOf<String>()
    private var made = 0

    fun check() {
        var start = Layout()
        repeat(random.nextInt(1, 12)) { start = add(start) }
        steps.clear()
        val written = act(start, ACTIONS)
        steps.add("-- since --")
        var current = written
        val since = if (random.nextInt(8) == 0) 0 else random.nextInt(1, 6)
        repeat(since) { current = act(current, ACTIONS + RELOOKS) }
        val result = takenBack(start, written, current)
        fun message(what: String) = "seed $seed: $what\n$steps\nbefore $start\nafter $written\ncurrent $current\nresult $result"
        if (current == written) assertEquals(start, result, message("nothing since, not as before"))
        valid(result, ::message)
        kept(start.spots(), written.spots(), current.spots(), result, ::message)
        assertEquals(result, takenBack(start, written, result), message("a second take-back changed something"))
    }

    private fun valid(result: Layout, message: (String) -> String) {
        val ids = (result.row + result.detail).map { it.id }
        assertEquals(ids.distinct(), ids, message("ids repeat"))
        for (detail in listOf(false, true)) {
            val grid = result.grid(detail)
            grid.forEachIndexed { i, w -> assertTrue(grid.take(i).free(detail, w.place!!), message("${w.id} overlaps or leaves the grid")) }
        }
    }

    private fun kept(before: Map<String, Spot>, after: Map<String, Spot>, now: Map<String, Spot>, result: Layout, message: (String) -> String) {
        val got = result.spots()
        fun taken(id: String, spot: Spot) = result.grid(spot.detail).any { it.id != id && it.place!!.overlaps(spot.widget.place!!) }
        for (id in before.keys + after.keys + now.keys) {
            val (b, a, c) = Triple(before[id], after[id], now[id])
            val r = got[id]
            when {
                b == a -> assertEquals(c, r, message("$id was not touched by the action"))
                b == null -> assertEquals(c?.takeUnless { it == a }, r, message("$id was added by the action"))
                a == null && c != null -> assertEquals(c, r, message("$id is back already"))
                a == null && r == null -> assertTrue(
                    result.grid(b.detail).freeSpots(b.detail, b.widget.place!!).isEmpty(),
                    message("$id has room to return"),
                )
                a == null -> {
                    assertEquals(b.look, r!!.look, message("$id returned in another look"))
                    if (b.slot != r.slot) assertTrue(taken(id, b), message("$id returned elsewhere though its cell is free"))
                }
                c == null -> assertEquals(null, r, message("$id was removed since"))
                b.slot != a.slot && c.slot != a.slot || b.look != a.look && c.look != a.look ->
                    assertEquals(c, r, message("$id was changed since what the action changed"))
                b.slot != a.slot && r?.slot != b.slot -> {
                    assertTrue(taken(id, b), message("$id did not go back though its cell is free"))
                    assertEquals(c, r, message("$id was refused its old cell"))
                }
                else -> {
                    assertEquals(if (b.slot != a.slot) b.slot else c.slot, r?.slot, message("$id slot"))
                    assertEquals(if (b.look != a.look) b.look else c.look, r?.look, message("$id look"))
                }
            }
        }
    }

    private fun act(layout: Layout, choices: List<String>): Layout {
        val choice = choices.random(random)
        val tiles = layout.spots().values.toList()
        if (choice == "add" || tiles.isEmpty()) return add(layout)
        val one = tiles.random(random)
        val (detail, widget) = one
        val others = layout.grid(detail).filter { it.id != widget.id }
        val place = widget.place!!
        steps.add("$choice ${widget.id}")
        return when (choice) {
            "remove" -> layout.with(detail, others)
            "move" -> {
                val to = random.nextBoolean()
                val left = layout.with(detail, others)
                val spot = left.grid(to).freeSpots(to, place).randomOrNull(random) ?: return layout
                if (to == detail) {
                    layout.with(to, layout.grid(to).map { if (it.id == widget.id) it.copy(place = spot) else it })
                } else {
                    left.with(to, left.grid(to) + widget.copy(place = spot))
                }
            }
            "swap" -> {
                val twin = others.filter { it.place!!.cols == place.cols && it.place!!.rows == place.rows }.randomOrNull(random) ?: return layout
                layout.with(
                    detail,
                    layout.grid(detail).map {
                        when (it.id) {
                            widget.id -> it.copy(place = twin.place)
                            twin.id -> it.copy(place = place)
                            else -> it
                        }
                    },
                )
            }
            "stretch" -> {
                val grown = sized(detail, place)
                layout.with(
                    detail,
                    layout.grid(detail).mapNotNull {
                        if (it.id == widget.id) it.copy(place = grown) else it.takeUnless { other -> other.place!!.overlaps(grown) }
                    },
                )
            }
            "remake" -> {
                val size = sized(detail, place).takeIf { others.free(detail, it) } ?: place
                val drawn = widget.copy(place = size, scene = SceneTile(ref = ElementRef(element = "made${made++}", device = ByteString.EMPTY)))
                layout.with(detail, layout.grid(detail).map { if (it.id == widget.id) drawn else it })
            }
            "recolour" -> layout.with(detail, layout.grid(detail).map { if (it.id == widget.id) it.copy(icon = "i${made++}") else it })
            else -> layout.with(detail, layout.grid(detail).map { if (it.id == widget.id) it.copy(label = "l${made++}") else it })
        }
    }

    private fun sized(detail: Boolean, place: Place): Place {
        val cols = random.nextInt(1, CARD_GRID_COLS - place.col + 1)
        val height = random.nextInt(1, minOf(2, rows(detail) - place.row) + 1)
        return place.copy(cols = cols, rows = height)
    }

    private fun add(layout: Layout): Layout {
        val detail = random.nextBoolean()
        val size = sized(detail, Place(col = 0, row = 0, cols = 1, rows = 1)).let { it.copy(cols = minOf(it.cols, 2)) }
        val at = size.copy(col = random.nextInt(CARD_GRID_COLS - size.cols + 1), row = random.nextInt(rows(detail) - size.rows + 1))
        val id = "t${made++}"
        steps.add("add $id")
        return layout.with(detail, layout.grid(detail).filterNot { it.place!!.overlaps(at) } + Widget(id = id, place = at))
    }

    private companion object {
        val ACTIONS = listOf("remove", "move", "swap", "stretch", "add", "remake")
        val RELOOKS = listOf("recolour", "relabel")
    }
}
