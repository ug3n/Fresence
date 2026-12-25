@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.batterySizes
import app.fresence.card.tile.cols
import app.fresence.card.tile.fits
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.rows
import app.fresence.card.tile.source
import fresence.content.v1.BatteryTile
import fresence.content.v1.Form
import fresence.content.v1.MediaTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import fresence.content.v1.Place as WirePlace

private const val LAYOUTS = 60
private const val EDITS = 80
private const val MAX_TILES = 8
private const val SEED = 20261216
private const val BATTERY_ONE_IN = 4

class GridEditsInvariantsTest {
    private fun tile(label: String, place: Place) = Widget(
        label = label,
        place = WirePlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows),
        media = MediaTile(),
        forms = if (place.size == GridSize(1, 1)) listOf(Form.FORM_VINYL) else emptyList(),
    )

    private fun battery(label: String, place: Place, devices: Int) = Widget(
        label = label,
        place = WirePlace(col = place.col, row = place.row, cols = place.cols, rows = place.rows),
        battery = BatteryTile(devices = listOf("a", "b", "c", "d").take(devices).map { it.encodeUtf8() }),
    )

    private fun layout(random: Random, kind: GridKind): List<Widget> {
        var widgets = emptyList<Widget>()
        repeat(random.nextInt(1, MAX_TILES + 1)) { n ->
            val devices = random.nextInt(1, 5)
            val batterySizes = batterySizes(devices).filter { it.rows <= kind.rows }
            val battery = random.nextInt(BATTERY_ONE_IN) == 0 && batterySizes.isNotEmpty()
            val size = if (battery) batterySizes.random(random) else GridSize(random.nextInt(1, GRID_COLUMNS + 1), random.nextInt(1, kind.rows + 1))
            val place = widgets.firstFree(size, kind) ?: return@repeat
            widgets = widgets + if (battery) battery("$kind$n", place, devices) else tile("$kind$n", place)
        }
        return widgets
    }

    private fun Widget.withoutPlace() = copy(place = null)

    private fun assertWhole(before: List<Widget>, after: List<Widget>, kind: GridKind, what: String) {
        assertEquals(before.map { it.label }, after.map { it.label }, "$what: a tile was lost, doubled or reordered")
        before.zip(after).forEach { (was, now) -> assertEquals(was.withoutPlace(), now.withoutPlace(), "$what: ${was.label} changed more than its place") }
        after.forEach { assertTrue(it.gridPlace.fitsIn(kind), "$what: ${it.label} at ${it.gridPlace} is outside the $kind grid") }
        after.forEachIndexed { i, a ->
            after.drop(i + 1).forEach { b ->
                assertTrue(
                    !a.gridPlace.overlaps(b.gridPlace),
                    "$what: ${a.label} at ${a.gridPlace} and ${b.label} at ${b.gridPlace} share a cell in the $kind grid",
                )
            }
        }
    }

    private fun assertOnlySizesItOffers(before: List<Widget>, after: List<Widget>, except: Int, what: String) {
        after.forEachIndexed { i, now ->
            val was = before[i].gridPlace.size
            assertTrue(i == except || now.gridPlace.size == was || now.fits(now.gridPlace.size), "$what: ${now.label} went from $was to ${now.gridPlace.size}")
        }
    }

    @Test
    fun aDropLeavesEveryTileInACellOfItsGridKeepsItsSizeAndLosesNone() {
        val random = Random(SEED)
        var moves = 0
        var refusals = 0
        for (kind in GridKind.entries) {
            repeat(LAYOUTS) { n ->
                var widgets = layout(random, kind)
                repeat(EDITS) { step ->
                    val index = random.nextInt(widgets.size)
                    val col = random.nextInt(-1, GRID_COLUMNS + 1)
                    val row = random.nextInt(-1, kind.rows + 1)
                    val what = "$kind layout $n edit $step: ${widgets[index].label} to $col,$row in ${widgets.map { it.label to it.gridPlace }}"
                    val target = widgets[index].gridPlace.copy(col = col, row = row)
                    val dropped = widgets.moveOrSwap(index, col, row, kind)
                    if (dropped == null) {
                        refusals++
                        return@repeat
                    }
                    assertTrue(target.fitsIn(kind), "$what: a drop outside the grid was accepted")
                    assertWhole(widgets, dropped, kind, what)
                    assertEquals(target, dropped[index].gridPlace, "$what: the dropped tile is not on its target")
                    widgets.indices.forEach {
                        assertEquals(widgets[it].gridPlace.size, dropped[it].gridPlace.size, "$what: ${widgets[it].label} changed size on a drop")
                    }
                    moves++
                    widgets = dropped
                }
            }
        }
        assertTrue(moves > LAYOUTS && refusals > LAYOUTS, "the drops moved $moves times and were refused $refusals times, too one-sided to prove anything")
    }

    @Test
    fun aStretchLeavesEveryTileInACellOfItsGridLosesNoneAndSqueezesOnlyToSizesItTakes() {
        val random = Random(SEED + 1)
        var changed = 0
        for (kind in GridKind.entries) {
            repeat(LAYOUTS) { n ->
                var widgets = layout(random, kind)
                repeat(EDITS) { step ->
                    val index = random.nextInt(widgets.size)
                    val edge = TileEdge.entries.random(random)
                    val line = random.nextInt(0, maxOf(GRID_COLUMNS, kind.rows))
                    val what = "$kind layout $n edit $step: ${widgets[index].label} $edge to line $line in ${widgets.map { it.label to it.gridPlace }}"
                    val stretched = widgets.stretchedEdge(index, edge, line, kind)
                    assertWhole(widgets, stretched, kind, what)
                    assertTrue(stretched[index].fits(stretched[index].gridPlace.size), "$what: the stretched tile took a size it does not offer")
                    assertOnlySizesItOffers(widgets, stretched, index, what)
                    if (stretched != widgets) changed++
                    widgets = stretched
                }
            }
        }
        assertTrue(changed > LAYOUTS, "only $changed stretches changed a layout")
    }

    @Test
    fun carryingATileToTheOtherGridLosesNoTileAndLeavesBothGridsWhole() {
        val random = Random(SEED + 3)
        var carried = 0
        for ((from, to) in listOf(GridKind.DETAIL to GridKind.ROW, GridKind.ROW to GridKind.DETAIL)) {
            repeat(LAYOUTS) { n ->
                val source = layout(random, from)
                val target = layout(random, to)
                val index = random.nextInt(source.size)
                val size = source[index].gridPlace.size
                if (size.rows > to.rows) return@repeat
                val place =
                    Place(
                        col = random.nextInt(0, GRID_COLUMNS - size.cols + 1),
                        row = random.nextInt(0, to.rows - size.rows + 1),
                        cols = size.cols,
                        rows = size.rows,
                    )
                val what = "$from to $to layout $n: ${source[index].label} to $place over ${target.map { it.label to it.gridPlace }}"
                val result = source.carriedAcross(index, target, place, from, to) ?: return@repeat
                carried++
                assertEquals(
                    (source + target).map {
                        it.label
                    }.sorted(),
                    (result.source + result.target).map { it.label }.sorted(),
                    "$what: a tile was lost or doubled",
                )
                assertWhole(result.source, result.source, from, what)
                assertWhole(result.target, result.target, to, what)
                assertEquals(place, result.target.single { it.label == source[index].label }.gridPlace, "$what: the carried tile is not on its place")
                assertEquals(
                    target.filter {
                        it.gridPlace.overlaps(place)
                    }.map { it.label }.toSet(),
                    result.displaced.map { it.label }.toSet(),
                    "$what: displaced are not the covered tiles",
                )
            }
        }
        assertTrue(carried > LAYOUTS / 2, "only $carried carries went through")
    }

    @Test
    fun aStretchThatPushesTilesOutOfTheGridParksOnlyTilesItHitsAndKeepsTheRestApart() {
        val random = Random(SEED + 2)
        var pushed = 0
        for (kind in GridKind.entries) {
            repeat(LAYOUTS) { n ->
                val widgets = layout(random, kind)
                val index = random.nextInt(widgets.size)
                val edge = TileEdge.entries.random(random)
                val line = random.nextInt(0, maxOf(GRID_COLUMNS, kind.rows))
                val what = "$kind layout $n: ${widgets[index].label} $edge to line $line in ${widgets.map { it.label to it.gridPlace }}"
                val out = widgets.pushedOut(index, edge, line, kind) ?: return@repeat
                pushed++
                assertEquals(widgets.map { it.label }, out.map { it.label }, "$what: a tile was lost, doubled or reordered")
                val parked = out.filter { !it.gridPlace.fitsIn(kind) }
                assertTrue(parked.isNotEmpty(), "$what: pushing out parked nobody")
                assertTrue(out[index].gridPlace.fitsIn(kind), "$what: the stretched tile itself was pushed out")
                val inside = out.filter { it.gridPlace.fitsIn(kind) }
                inside.forEachIndexed { i, a ->
                    inside.drop(i + 1).forEach { b -> assertTrue(!a.gridPlace.overlaps(b.gridPlace), "$what: ${a.label} and ${b.label} share a cell") }
                }
            }
        }
        assertTrue(pushed > 0, "no stretch pushed a tile out of any layout")
    }
}
