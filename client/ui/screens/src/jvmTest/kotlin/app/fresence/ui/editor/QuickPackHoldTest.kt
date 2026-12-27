@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runDesktopComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SLOT = "quick_slot"
private const val SETTLE_FRAMES = 90
private const val MAX_STEP_PX = 4
private const val MAX_END_STEP_PX = 6

class QuickPackHoldTest {
    @Test
    fun theQuickPanelClosesDownToTheButtonWithoutAJumpInHeight() = closeTheWideButton(fontScale = 1f)

    @Test
    fun theQuickPanelClosesDownToATallButtonAtALargeFont() = closeTheWideButton(fontScale = LARGE_FONT)

    private fun closeTheWideButton(fontScale: Float) {
        val packs = QuickPacks(listOf("A", "B", "C"), current = 1, onHover = {}, onEnd = {})
        runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            var holdMs = 0L
            setContent {
                holdMs = LocalViewConfiguration.current.longPressTimeoutMillis
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            PacksSlot(mutableStateOf(true), { packs }, Modifier.testTag(SLOT)) { PacksButton({}, it) }
                        }
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            val buttonHeight = litHeight()
            onNodeWithTag(SLOT).performTouchInput { down(center) }
            mainClock.advanceTimeBy(holdMs + OPEN_MS)
            onNodeWithTag(SLOT).performTouchInput { up() }

            val heights = buildList {
                repeat(SETTLE_FRAMES) {
                    mainClock.advanceTimeByFrame()
                    add(litHeight())
                }
            }
            val jumps = heights.zipWithNext { a, b -> abs(a - b) }
            assertTrue(jumps.all { it <= MAX_STEP_PX }, "the panel height jumped by ${jumps.max()}px in one frame: $heights")
            assertEquals(buttonHeight, heights.last(), "the panel rests at the button's own height")
        }
    }

    @Test
    fun theQuickPanelOfAButtonAtTheLeftEdgeStaysInsideTheScreen() {
        val packs = QuickPacks(listOf("A", "B", "C"), current = 1, onHover = {}, onEnd = {})
        runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            var holdMs = 0L
            setContent {
                holdMs = LocalViewConfiguration.current.longPressTimeoutMillis
                MaterialTheme {
                    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.CenterStart) {
                        PacksSlot(mutableStateOf(true), { packs }, Modifier.testTag(SLOT)) { PacksButton({}, it) }
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            onNodeWithTag(SLOT).performTouchInput { down(center) }
            mainClock.advanceTimeBy(holdMs + OPEN_MS)

            val pixels = onRoot().captureToImage().toPixelMap()
            val row = pixels.height / 2
            val first = (0 until pixels.width).first { x -> pixels[x, row].let { it.red + it.green + it.blue > BACKGROUND_SUM } }
            assertTrue(first >= MIN_EDGE_PX, "the panel starts at x=$first, against the screen edge")
        }
    }

    @Test
    fun theSmallPillIsOneShapeAllTheWayDownFromTheQuickPanel() = holdAndRelease(compact = 1f)

    @Test
    fun theFullWidthButtonIsOneShapeAllTheWayDownFromTheQuickPanel() = holdAndRelease(compact = 0f)

    @Test
    fun theHalfWidthButtonIsOneShapeAllTheWayDownFromTheQuickPanel() = holdAndRelease(compact = 0f, ownCard = true)

    @Test
    fun aButtonShrinkingIntoThePillDuringAHoldStaysOneShape() = holdAndRelease(compact = 0f, whileHeld = 1f)

    @Test
    fun theSmallPillIsOneShapeAtALargeFont() = holdAndRelease(compact = 1f, fontScale = LARGE_FONT)

    @Test
    fun theFullWidthButtonIsOneShapeAtALargeFont() = holdAndRelease(compact = 0f, fontScale = LARGE_FONT)

    private fun holdAndRelease(compact: Float, whileHeld: Float = compact, ownCard: Boolean = false, fontScale: Float = 1f) {
        val packs = QuickPacks(listOf("A", "B", "C"), current = 1, onHover = {}, onEnd = {})
        runDesktopComposeUiTest(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            var holdMs = 0L
            var small by mutableFloatStateOf(whileHeld)
            val shown = mutableStateOf(true)
            setContent {
                holdMs = LocalViewConfiguration.current.longPressTimeoutMillis
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    MaterialTheme(darkColorScheme()) {
                        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            PackStrip(shown, { packs }, {}, {}, ownCard, {}, { small }, { 0f }, Modifier.padding(horizontal = EditorPadding).testTag(SLOT))
                        }
                    }
                }
            }
            repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }
            val rest = shape()
            small = compact
            repeat(SETTLE_FRAMES) { mainClock.advanceTimeByFrame() }

            val frames = mutableListOf(shape())
            fun advance(count: Int) = repeat(count) {
                mainClock.advanceTimeByFrame()
                frames += shape()
            }
            onNodeWithTag(SLOT).performTouchInput { down(center) }
            mainClock.advanceTimeBy(holdMs)
            advance(SETTLE_FRAMES)
            small = whileHeld
            advance(SETTLE_FRAMES)
            onNodeWithTag(SLOT).performTouchInput { up() }
            val released = frames.size
            advance(SETTLE_FRAMES)

            frames.drop(released).forEachIndexed { index, it ->
                assertTrue(it.uneven <= FILL_TOLERANCE, "frame $index after the release shows two shapes: ${it.fills}")
            }
            val jumps = frames.drop(released - 1).zipWithNext { a, b -> abs(a.height - b.height) to a.fill.distance(b.fill) }
            assertTrue(jumps.all { it.first <= MAX_END_STEP_PX }, "height jumped:${frames.drop(released).map { it.height }}")
            assertTrue(jumps.all { it.second <= FILL_TOLERANCE }, "fill jumped: ${jumps.map { it.second }}")
            assertEquals(rest.height, frames.last().height, "the button rests at its own height")
            assertTrue(rest.fill.distance(frames.last().fill) <= FILL_TOLERANCE, "the button rests in its own fill")
        }
    }

    private class Shape(val fills: List<Color>) {
        val height = fills.size
        val fill = fills[fills.size / 2]
        val uneven = fills.drop(EDGE_PX).dropLast(EDGE_PX).maxOfOrNull { it.distance(fill) } ?: 0f
    }

    private fun androidx.compose.ui.test.ComposeUiTest.shape(): Shape {
        val pixels = onRoot().captureToImage().toPixelMap()
        val middle = onNodeWithTag(SLOT).fetchSemanticsNode().boundsInRoot.center.y.toInt()
        fun lit(x: Int, y: Int) = pixels[x, y].let { it.red + it.green + it.blue > BACKGROUND_SUM }
        val x = (0 until pixels.width).first { lit(it, middle) } + PROBE_INSET_PX
        val top = (middle downTo 0).takeWhile { lit(x, it) }.last()
        val bottom = (middle until pixels.height).takeWhile { lit(x, it) }.last()
        return Shape((top..bottom).map { pixels[x, it] })
    }

    private fun androidx.compose.ui.test.ComposeUiTest.litHeight(): Int {
        val pixels = onNodeWithTag(SLOT).captureToImage().toPixelMap()
        val x = pixels.width / 2
        val lit = (0 until pixels.height).filter { y -> pixels[x, y].let { it.red + it.green + it.blue > BACKGROUND_SUM } }
        return if (lit.isEmpty()) 0 else lit.last() - lit.first() + 1
    }

    private companion object {
        const val OPEN_MS = 600L
        const val MIN_EDGE_PX = 6
        const val BACKGROUND_SUM = 0.02f
        const val LARGE_FONT = 2f
        const val PROBE_INSET_PX = 8
        const val EDGE_PX = 2
        const val FILL_TOLERANCE = 0.04f

        fun Color.distance(other: Color) = maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))
    }
}
