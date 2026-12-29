package app.fresence.ui.factory

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import app.fresence.card.scene.sceneSpan
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.WorkTile
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.editor.EditorCardPictures
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.flightLandsProblem
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.retreatProblem
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.traceFrames
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val WIDTH = 412f
private const val HEIGHT = 892f
private const val SETTLE_MS = 2_000L
private const val FRAMES = 70
private const val NEAR = 0.02f
private const val PATCH = 12
private const val OVERSHOOT_DP = 3f
private const val STEADY_PX = 2f
private val MADE_AT = Instant.parse("2026-12-27T15:00:00Z")
private val RED = Color(0xFFFF0000)
private val GREEN = Color(0xFF00FF00)
private val BLUE = Color(0xFF0000FF)

@OptIn(ExperimentalTestApi::class)
class FactoryCardWaitTest : MainClockTest() {
    private var page by mutableStateOf<FactoryPage>(asked(emptyList()))
    private val tiles = listOf(
        tile("red", "#FF0000", TileSize(2, 1)),
        tile("green", "#00FF00", TileSize(1, 1)),
        tile("blue", "#0000FF", TileSize(2, 2)),
    )

    @Test
    fun theFigureShrinksIntoTheStatusLineInOneMove() = onPhone {
        page = asked(tiles.take(1))
        val trace = traceFrames(FRAMES, tags = listOf(WAIT_FIGURE_TAG))
        val seen = trace.bounds.getValue(WAIT_FIGURE_TAG).filterNotNull()
        val steps = seen.zipWithNext { a, b -> hypot(b.center.x - a.center.x, b.center.y - a.center.y) }

        assertTrue(seen.first().width > 3 * seen.last().width, "the figure starts ${seen.first()} and ends ${seen.last()}")
        assertNull(jumpProblem("figure", steps))
        assertNull(retreatProblem("figure across", seen.map { it.center.x }, OVERSHOOT_DP))
        assertNull(retreatProblem("figure down", seen.map { it.center.y }, OVERSHOOT_DP))
    }

    @Test
    fun theTilesLandWhereTheFinishedCardDrawsThem() {
        for ((name, color) in mapOf("red" to RED, "green" to GREEN, "blue" to BLUE)) {
            page = asked(emptyList())
            onPhone { landsInItsPlace(name, color, onTop = tiles.sortedBy { it.id == name }) }
        }
    }

    @Test
    fun aTileChangedRightAfterItWasMadeDoesNotFlyInAgain() = runSkikoOnMainClock(Size(WIDTH, HEIGHT)) {
        mainClock.autoAdvance = false
        val waits = TileWaitState(Tiles(tileAgentHost = null), CustomCards.None, CoroutineScope(Dispatchers.Unconfined))
        waits.slots.figure = Rect(100f, 700f, 140f, 740f)
        waits.slots.bounds["t"] = Rect(200f, 100f, 280f, 180f)
        waits.slots.looks["t"] = {}
        setContent { MaterialTheme { TileLanding(waits) } }

        fun flightsAfterARun(fresh: Boolean): Int {
            waits.send(TileWaitEvent.Ran(TileRun.Drawing("t", "Helper", MADE_AT), card = false, fresh = fresh))
            repeat(2) { mainClock.advanceTimeByFrame() }
            waits.send(TileWaitEvent.Ran(TileRun.Made("t", "Helper", card = false), card = false))
            repeat(2) { mainClock.advanceTimeByFrame() }
            return onAllNodesWithTag(TILE_FLIGHT_TAG).fetchSemanticsNodes().size
        }

        assertEquals(1, flightsAfterARun(fresh = true), "a new tile flies in")
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(TileWait.Quiet, waits.wait.value)
        assertEquals(0, flightsAfterARun(fresh = false), "a changed tile is already in its cell")
    }

    private fun ComposeUiTest.landsInItsPlace(name: String, color: Color, onTop: List<WorkTile>) {
        fun seen() = traceFrames(0, pixels = true).images.single().boundsOf(color)
        page = asked(onTop)
        mainClock.advanceTimeBy(SETTLE_MS)
        val from = checkNotNull(seen()) { "$name is not on the waiting plate" }
        page = FactoryPage.CardDone(card, onTop.associate { it.id to it.drawing }, null, working = false, button = FactoryButton.PLACE)
        val path = traceFrames(FRAMES, pixels = true).images.map { it.boundsOf(color) }
        mainClock.advanceTimeBy(SETTLE_MS)
        val to = checkNotNull(seen()) { "$name is not on the finished card" }

        assertTrue(path.none { it == null }, "$name vanished on its way: $path")
        assertTrue(abs(checkNotNull(path.first()).top - from.top) <= STEADY_PX, "$name left $from at ${path.first()}")
        assertNull(flightLandsProblem(name, path, to, density = 1f, landTolerancePx = STEADY_PX))
    }

    private fun onPhone(check: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(WIDTH, HEIGHT)) {
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(MADE_AT), LocalZone provides TimeZone.UTC) {
                MaterialTheme { FactoryPages(page, "", FactoryEvents(), pictures = EditorCardPictures) }
            }
        }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(SETTLE_MS)
        check()
    }
}

private fun asked(tiles: List<WorkTile>) = FactoryPage.CardAsk(
    makeup = CardMakeup.OWN,
    away = false,
    wish = FirstWish(
        "A card about the sea",
        FactoryLine.Drawing("OpenCode"),
        CardWork(if (tiles.isEmpty()) CardStage.Reading else CardStage.Drawing(tiles.size), tiles = tiles),
    ),
)

private fun sized(plate: String, size: TileSize) = Scene(plate = plate, width = sceneSpan(size.cols.coerceAtLeast(2)), height = sceneSpan(size.rows))

private fun tile(id: String, plate: String, size: TileSize) =
    WorkTile(id, size, SceneDrawing(tile = id, scene = sized(plate, size), cols = size.cols, rows = size.rows))

private fun placed(tile: String, col: Int, row: Int, cols: Int, rows: Int) = Widget(
    id = "w$tile",
    place = Place(col = col, row = row, cols = cols, rows = rows),
    scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + tile)),
)

private val card = CustomCard(
    "sea",
    "Sea",
    Layout(row = listOf(placed("green", 3, 0, 1, 1)), detail = listOf(placed("blue", 0, 0, 2, 2), placed("red", 2, 1, 2, 1))),
    CardMakeup.OWN,
    MADE_AT,
    null,
)

private fun PixelMap.boundsOf(color: Color): Rect? {
    fun painted(x: Int, y: Int) = this[x, y].let {
        abs(it.red - color.red) <= NEAR && abs(it.green - color.green) <= NEAR && abs(it.blue - color.blue) <= NEAR
    }

    // Subpixel text can hold single dots of a pure colour, so a dot counts only as a part of a solid patch.
    fun solid(x: Int, y: Int) = painted(x, y) && listOf(x - PATCH, x + PATCH).any { it in 0 until width && painted(it, y) }
    var found: Rect? = null
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (!solid(x, y)) continue
            val dot = Rect(x.toFloat(), y.toFloat(), x + 1f, y + 1f)
            found = found?.let { Rect(minOf(it.left, dot.left), minOf(it.top, dot.top), maxOf(it.right, dot.right), maxOf(it.bottom, dot.bottom)) } ?: dot
        }
    }
    return found
}
