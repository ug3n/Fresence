package app.fresence.card.tile

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.TileSwapFixtures
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.editor.moved
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.traceFrames
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val SWAP_FRAMES = 70
private const val STEP_SHARE = 0.25f
private const val STILL_INK = 0.005f
private const val SWEEP_INK = 0.01f
private const val MOVED_PX = 2f
private const val SCENE_LEVEL = 0.6f
private const val IDLE_BUDGET_MS = 500
private const val LOST_FRAMES = 6
private val RowHeight = 26.dp
private val RowWidth = 144.dp
private val RowInset = 8.dp

@OptIn(ExperimentalTestApi::class)
class BatterySwapTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val pc = DeviceId("pc".encodeUtf8())
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun element(level: Float, charging: Boolean) = Element(
        id = "battery",
        battery = Battery(level = level, charging = charging),
        observed_at = com.squareup.wire.Instant.ofEpochSecond(now.epochSeconds, 0),
        valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
    )

    private fun view(place: Place, level: Float, charging: Boolean, second: Boolean = false, laptopTells: Boolean = true): WidgetView {
        val ids = if (second) listOf(pc, laptop) else listOf(pc)
        val card = Card(
            devices = ids.map { Device(device_id = it.bytes, name = "Device", kind = DeviceKind.DEVICE_KIND_DESKTOP) },
            layout = Layout(row = listOf(Widget(place = place, battery = BatteryTile(devices = ids.map { it.bytes })))),
        )
        val told = mapOf(pc to element(level, charging), laptop to element(0.5f, false).takeIf { laptopTells })
        val elements = told.mapValues { (_, battery) -> listOfNotNull(battery).associateBy { ElementId("battery") } }
        return resolveCard(card, ids.toSet(), elements, now).row.single()
    }

    private val square = Place(cols = 1, rows = 1)
    private val wide = Place(cols = 2, rows = 1)

    private fun ComposeUiTest.show(shown: androidx.compose.runtime.MutableState<WidgetView>, width: Dp, height: Dp) =
        setContent { TileTime(now) { MaterialTheme { WidgetTile(shown.value, null, null, false, Modifier.size(width, height)) } } }

    private fun ComposeUiTest.slot(id: String) = onNode(SemanticsMatcher.expectValue(TileSlot, id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.px(dp: Dp) = with(density) { dp.toPx() }

    private fun androidx.compose.ui.graphics.Color.distance(other: androidx.compose.ui.graphics.Color) =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))

    private fun ComposeUiTest.boltCount(): Int {
        val bolts = onAllNodes(SemanticsMatcher.expectValue(TileSlot, "first_bolt"), useUnmergedTree = true)
        return bolts.fetchSemanticsNodes().size
    }
    private fun ComposeUiTest.valueTrace(from: WidgetView, to: WidgetView, boltAtEnd: Int) {
        val shown = mutableStateOf(from)
        show(shown, 80.dp, 80.dp)
        waitForIdle()
        mainClock.autoAdvance = false
        val trace = traceFrames(SWAP_FRAMES, probes = mapOf("value x" to { slot("first_value").left })) { if (it == 0) shown.value = to }
        val x = trace.series.getValue("value x")
        assertTrue(abs(x.last() - x.first()) > MOVED_PX, "the value should glide sideways as the bolt changes, x per frame $x")
        trace.assertContinuousValue("value x", minJump = 1f)
        assertEquals(boltAtEnd, boltCount(), "the bolt slot should be $boltAtEnd once the swap has settled")
    }

    @Test
    fun aRowTextWhoseBoundsAnimateDoesNotKeepTheLayoutInvalidating() = runComposeUiTest {
        val battery = TileSwapFixtures.kinds(now).first { it.name == "battery" }
        val shown = mutableStateOf(battery.state("discharging").view)
        setContent {
            TileTime(now) {
                CompositionLocalProvider(LocalTileMotion provides true) {
                    MaterialTheme { CardGrid(listOf(shown.value), GridKind.DETAIL, null, null, Modifier.width(336.dp)) }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        shown.value = battery.state("two-tall").view
        repeat(125) {
            mainClock.advanceTimeBy(16)
            val started = System.nanoTime()
            waitForIdle()
            val spent = (System.nanoTime() - started) / 1_000_000
            assertTrue(spent < IDLE_BUDGET_MS, "waitForIdle took $spent ms while the rows move, the fit of a row text keeps invalidating the layout")
        }
    }

    @Test
    fun aRowWhoseReadingIsLostForAMomentKeepsItsPercent() = runComposeUiTest {
        val shown = mutableStateOf(view(wide, SCENE_LEVEL, charging = false, second = true))
        show(shown, 200.dp, 80.dp)
        waitForIdle()
        onNodeWithText("50%", useUnmergedTree = true).assertExists()
        mainClock.autoAdvance = false
        shown.value = view(wide, SCENE_LEVEL, charging = false, second = true, laptopTells = false)
        repeat(LOST_FRAMES) {
            mainClock.advanceTimeByFrame()
            onNodeWithText("50%", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun theBoltEnteringDoesNotJumpThePercentSidewaysInOneFrame() = runComposeUiTest {
        valueTrace(view(square, SCENE_LEVEL, charging = false), view(square, SCENE_LEVEL, charging = true), boltAtEnd = 1)
    }

    @Test
    fun theBoltLeavingDoesNotJumpThePercentSidewaysInOneFrame() = runComposeUiTest {
        valueTrace(view(square, SCENE_LEVEL, charging = true), view(square, SCENE_LEVEL, charging = false), boltAtEnd = 0)
    }

    @Test
    fun aLowChargeRecolorsTheFillGraduallyInsteadOfSteppingItInOneFrame() = runComposeUiTest {
        val shown = mutableStateOf(view(wide, 0.5f, charging = false))
        show(shown, 160.dp, 72.dp)
        waitForIdle()
        mainClock.autoAdvance = false
        val at = px(20.dp).toInt() to px(4.dp).toInt()
        val trace = traceFrames(SWAP_FRAMES, pixels = true) { if (it == 0) shown.value = view(wide, 0.2f, charging = false) }
        val colors = trace.images.map { it[at.first, at.second] }
        val moved = colors.first().distance(colors.last())
        val largest = colors.zipWithNext { a, b -> a.distance(b) }.max()
        assertTrue(moved > 0.05f, "the low fill should take another colour, moved $moved")
        assertTrue(largest < STEP_SHARE * moved, "the fill colour stepped $largest in one frame of a $moved change")
    }

    private fun app.fresence.uikit.FrameTrace.peakChange(region: Rect): Float {
        val first = images.first()
        var peak = 0f
        for (image in images) {
            for (x in region.left.toInt() until region.right.toInt()) {
                for (y in region.top.toInt() until region.bottom.toInt()) peak = maxOf(peak, image[x, y].distance(first[x, y]))
            }
        }
        return peak
    }

    private class Row(val region: Rect, val inside: Rect)

    private fun ComposeUiTest.firstRow(): Row {
        val device = slot("first_device")
        val height = px(RowHeight)
        val left = device.left - px(3.dp)
        val top = device.center.y - height / 2
        val end = left + px(RowWidth) * SCENE_LEVEL
        val corner = height / 2 * 0.2f
        val outside = Rect(end - corner, top, end, top + corner)
        val inside = Rect(end - px(12.dp), device.center.y - px(3.dp), end - px(4.dp), device.center.y + px(3.dp))
        return Row(outside, inside)
    }

    private fun ComposeUiTest.rowTrace(from: Boolean, to: Boolean): Pair<Row, app.fresence.uikit.FrameTrace> {
        val shown = mutableStateOf(view(wide, SCENE_LEVEL, charging = from, second = true))
        show(shown, 160.dp, 72.dp)
        waitForIdle()
        mainClock.autoAdvance = false
        val row = firstRow()
        val trace = traceFrames(SWAP_FRAMES, pixels = true) { if (it == 0) shown.value = view(wide, SCENE_LEVEL, charging = to, second = true) }
        return row to trace
    }

    @Test
    fun thePlugInSweepDoesNotPaintOutsideTheRoundedEndOfTheFill() = runComposeUiTest {
        val (row, trace) = rowTrace(from = false, to = true)
        val painted = trace.peakChange(row.inside)
        assertTrue(painted > SWEEP_INK, "the sweep should cross the fill, its ink peaked at $painted")
        val leaked = trace.peakChange(row.region)
        assertTrue(leaked < STILL_INK, "the sweep painted $leaked outside the rounded end of the fill")
    }

    @Test
    fun unpluggingDoesNotSweepTheFill() = runComposeUiTest {
        val (row, trace) = rowTrace(from = true, to = false)
        val painted = trace.peakChange(row.inside)
        assertTrue(painted < STILL_INK, "unplugging swept the fill, ink peaked at $painted")
    }

    @Test
    fun openingARoomOfAChargingBatteryDoesNotSweepTheFill() = runComposeUiTest {
        val shown = mutableStateOf(view(wide, SCENE_LEVEL, charging = true, second = true))
        mainClock.autoAdvance = false
        show(shown, 160.dp, 72.dp)
        mainClock.advanceTimeByFrame()
        val row = firstRow()
        val trace = traceFrames(SWAP_FRAMES, pixels = true)
        val painted = trace.peakChange(row.inside)
        assertTrue(painted < STILL_INK, "a charging battery swept on first composition, ink peaked at $painted")
    }
}
