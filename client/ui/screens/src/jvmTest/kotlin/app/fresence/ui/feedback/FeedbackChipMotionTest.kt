@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.feedback

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.SlidingKeyboard
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.platform.LogSharing
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.ScreenshotSource
import app.fresence.ui.report.FeedbackRequest
import app.fresence.uikit.LocalKeyboardInsets
import app.fresence.uikit.captureToImage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val FRAME_MS = 16L
private const val SETTLED_MS = 1000L
private const val JUMP_SHARE = 0.6f
private const val EDGE_PX = 4
private const val CHIP_MID_PX = 16
private const val FORM_WIDTH_DP = 300
private const val PICKED_SIDE = 16
private const val KEYBOARD_PX = 1
private const val KEYBOARD_SHARE = 3
private const val KEYBOARD_FRAMES = 18
private const val FRAMES_BEFORE_KEYBOARD = 6
private const val TITLE = "Report a problem"
private const val MIN_CHANGE = 1f
private const val FIELD_PLACEHOLDER = "What happened? What were you doing?"
private const val ADD_SCREENSHOT = "Add a screenshot"
private const val SCREENSHOT = "Screenshot"
private const val LOG = "Last day of logs"

@OptIn(ExperimentalTestApi::class)
class FeedbackChipMotionTest : MainClockTest() {
    private class ChipPlatform : BarePlatform() {
        override val logSharing = object : LogSharing {
            override suspend fun logs(): String = ""

            override suspend fun share(description: String) = Unit
        }
        override val screenshots = object : ScreenshotSource {
            override suspend fun pick(): ImageBitmap = ImageBitmap(PICKED_SIDE, PICKED_SIDE)

            override fun pasted(): ImageBitmap? = null
        }
    }

    private fun ComposeUiTest.feedback(keyboard: SlidingKeyboard, content: @Composable (FeedbackState, Platform) -> Unit) = setContent {
        val agent = remember { SampleAgent(DemoClock()) }
        val platform = remember { ChipPlatform() }
        val state = remember(agent) { FeedbackState(agent, platform.sentReports, "test") }
        DisposableEffect(state) { onDispose { state.close() } }
        WithRunner {
            TileTime(Instant.parse("2026-10-06T10:00:00Z"), LocalKeyboardInsets provides keyboard.insets) {
                MaterialTheme(motionScheme = MotionScheme.expressive()) { content(state, platform) }
            }
        }
    }

    private fun ComposeUiTest.form(request: State<FeedbackRequest> = mutableStateOf(FeedbackRequest())) =
        feedback(SlidingKeyboard().apply { stand(KEYBOARD_PX) }) { state, platform ->
            Column(Modifier.width(FORM_WIDTH_DP.dp)) {
                FeedbackForm(state, platform, request.value, onDone = {})
            }
        }

    private fun ComposeUiTest.chip(vararg texts: String): SemanticsNodeInteraction =
        onNode(hasClickAction() and texts.map { hasText(it) }.reduce { a, b -> a or b })

    private fun ComposeUiTest.frames(sample: () -> Float): List<Float> {
        val values = mutableListOf(sample())
        var elapsed = 0L
        while (elapsed < SETTLED_MS) {
            mainClock.advanceTimeBy(FRAME_MS)
            elapsed += FRAME_MS
            values += sample()
        }
        return values
    }

    private fun assertGradual(what: String, values: List<Float>) {
        val total = values.last() - values.first()
        assertTrue(abs(total) > MIN_CHANGE, "$what did not change: ${values.first()} to ${values.last()}")
        val biggestStep = values.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(biggestStep <= abs(total) * JUMP_SHARE, "$what jumped $biggestStep of $total in one frame")
        assertTrue(
            values.any {
                abs(it - values.first()) > MIN_CHANGE && abs(it - values.last()) > MIN_CHANGE
            },
            "$what has no frame between its start and its end",
        )
    }

    private fun SemanticsNodeInteraction.fill(): Float = captureToImage().toPixelMap()[EDGE_PX, CHIP_MID_PX].let { px ->
        (px.alpha + px.red + px.green + px.blue) * 255f
    }

    @Test
    fun theScreenshotChipGrowsToItsAttachedWidthInsteadOfJumping() = runOnMainClock {
        form()
        mainClock.autoAdvance = false
        chip(ADD_SCREENSHOT).performClick()

        val widths = frames { chip(ADD_SCREENSHOT, SCREENSHOT).fetchSemanticsNode().size.width.toFloat() }

        assertGradual("the screenshot chip width", widths)
    }

    @Test
    fun theScreenshotChipNeverLeavesItsSlotEmptyThroughTheSwap() = runOnMainClock {
        form()
        mainClock.autoAdvance = false
        chip(ADD_SCREENSHOT).performClick()

        repeat((SETTLED_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            val node = chip(ADD_SCREENSHOT, SCREENSHOT).fetchSemanticsNode()
            assertTrue(node.size.width > 0 && node.size.height > 0, "the chip slot is empty at ${it * FRAME_MS} ms")
        }
    }

    @Test
    fun theScreenshotChipFillsItsColourOverTimeWhenItIsAttached() = runOnMainClock {
        form()
        mainClock.autoAdvance = false
        chip(ADD_SCREENSHOT).performClick()

        val fills = frames { chip(ADD_SCREENSHOT, SCREENSHOT).fill() }

        assertGradual("the screenshot chip fill", fills)
    }

    @Test
    fun theLogChipFillsItsColourOverTimeWhenItIsSwitchedOn() = runOnMainClock {
        form()
        mainClock.autoAdvance = false
        chip(LOG).performClick()

        val fills = frames { chip(LOG).fill() }

        assertGradual("the log chip fill", fills)
    }

    @Test
    fun theSheetTitleDoesNotOvershootWhenTheKeyboardRisesWithTheSheet() = runOnMainClock {
        val keyboard = SlidingKeyboard()
        var window = 0
        mainClock.autoAdvance = false
        feedback(keyboard) { state, platform ->
            window = LocalWindowInfo.current.containerSize.height
            FeedbackSheet(state, platform, FeedbackRequest(), onReports = {}, onDismiss = {})
        }
        val tops = mutableListOf<Float>()
        fun sample() {
            mainClock.advanceTimeByFrame()
            onAllNodesWithText(TITLE).fetchSemanticsNodes().firstOrNull()?.let { tops += it.boundsInWindow.top }
        }
        repeat(FRAMES_BEFORE_KEYBOARD) { sample() }

        keyboard.slideTo(window / KEYBOARD_SHARE, KEYBOARD_FRAMES) { sample() }
        repeat((SETTLED_MS / FRAME_MS).toInt()) { sample() }

        val overshoot = tops.last() - tops.filter { it > 0f }.min()
        assertTrue(overshoot <= MIN_CHANGE, "the title rose $overshoot px above its place: $tops")
    }

    @Test
    fun theCrashNoteGrowsInsteadOfPoppingIn() = runOnMainClock {
        val request = mutableStateOf(FeedbackRequest())
        form(request)
        mainClock.autoAdvance = false
        request.value = FeedbackRequest(afterCrash = true)

        val fieldTops = frames { onNodeWithText(FIELD_PLACEHOLDER).fetchSemanticsNode().boundsInRoot.top }

        assertGradual("the message field under the crash note", fieldTops)
    }
}
