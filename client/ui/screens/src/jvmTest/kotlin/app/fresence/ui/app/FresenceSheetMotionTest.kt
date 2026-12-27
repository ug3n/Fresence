package app.fresence.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalKeyboardInsets
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val SHOW_MS = 1500L
private const val MAX_OVERSHOOT_DP = 1f
private const val REST_BAND_DP = 1f
private const val MAX_REST_MS = 500L
private const val SLIDE_FRAMES = 18
private const val SETTLE_MS = 1500L
private const val NEARLY_RISEN_PX = 2f
private const val SLACK_PX = 3f
private const val PROBE_PX = 2
private const val SCROLL_PX = 200f
private const val LIST = "sheet_list"
private val TALL = 200.dp
private val SHORT = 120.dp

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class FresenceSheetMotionTest {
    private class Rise(val tops: List<Float>) {
        val rest get() = tops.last()
        val overshoot get() = rest - tops.min()
        val restMs get() = (tops.indexOfLast { kotlin.math.abs(it - rest) > REST_BAND_DP } + 1) * FRAME_MS
    }

    private fun rise(sheet: @Composable (@Composable () -> Unit) -> Unit): Rise {
        val tops = mutableListOf<Float>()
        runComposeUiTest {
            var top = Float.NaN
            mainClock.autoAdvance = false
            setContent {
                MaterialTheme(motionScheme = MotionScheme.expressive()) {
                    WithRunner { sheet { Box(Modifier.height(240.dp).onGloballyPositioned { top = it.positionInWindow().y }) } }
                }
            }
            repeat((SHOW_MS / FRAME_MS).toInt()) {
                mainClock.advanceTimeBy(FRAME_MS)
                if (!top.isNaN()) tops += top / density.density
            }
        }
        return Rise(tops)
    }

    @Test
    fun aFresenceSheetRisesWithoutPassingItsPlaceAndRestsQuickly() {
        val rise = rise { content -> FresenceSheet(onDismiss = {}) { content() } }
        assertTrue(rise.tops.size > 10 && rise.tops.first() > rise.rest, "the sheet did not rise: ${rise.tops}")
        assertTrue(rise.overshoot < MAX_OVERSHOOT_DP, "overshoot ${rise.overshoot} dp, rise ${rise.tops}")
        assertTrue(rise.restMs <= MAX_REST_MS, "rests after ${rise.restMs} ms, rise ${rise.tops}")
    }

    @Test
    fun theBareMaterialSheetOnTheExpressiveSchemeOvershootsSoTheTestSeesIt() {
        val rise = rise { content ->
            ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), dragHandle = null) { content() }
        }
        assertTrue(rise.overshoot >= MAX_OVERSHOOT_DP, "the control no longer overshoots (${rise.overshoot} dp), the test cannot tell: ${rise.tops}")
    }

    private fun listInASheet(check: ComposeUiTest.(top: () -> Float) -> Unit) = runComposeUiTest {
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                WithRunner {
                    FresenceSheet(onDismiss = {}) {
                        Column(Modifier.height(240.dp).verticalScroll(rememberScrollState()).testTag(LIST)) {
                            repeat(12) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                        }
                    }
                }
            }
        }
        waitForIdle()
        check { onNodeWithTag(LIST).fetchSemanticsNode().positionInRoot.y }
    }

    @Test
    fun aScrollNoFingerMadeLeavesTheSheetInPlace() = listInASheet { top ->
        val rest = top()
        onNodeWithTag(LIST).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -SCROLL_PX) }
        waitForIdle()
        assertEquals(rest, top(), "a scroll past the top of the list moved the sheet")
    }

    @Test
    fun aFingerPullingPastTheTopOfTheListDragsTheSheet() = listInASheet { top ->
        val rest = top()
        onNodeWithTag(LIST).performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(0f, SCROLL_PX / 8), delayMillis = 16) }
        }
        waitForIdle()
        assertTrue(top() > rest + SCROLL_PX / 4, "the sheet stayed at ${top()}, rest $rest")
    }

    private class Sheet(private val test: ComposeUiTest, private val keyboard: SlidingKeyboard, initial: Dp) {
        var content by mutableStateOf(initial)
        var top = Float.NaN
        var bottom = Float.NaN
        var window = 0
        var onFrame = {}

        fun frame() {
            test.mainClock.advanceTimeBy(FRAME_MS)
            onFrame()
        }

        fun slide(rest: Int, eachFrame: (Int) -> Unit = {}) = keyboard.slideTo(rest, SLIDE_FRAMES) {
            frame()
            eachFrame(it)
        }

        fun show(height: Int, rest: Int = height) {
            keyboard.rest = rest
            keyboard.height = height
            frame()
        }

        fun settle() = repeat((SETTLE_MS / FRAME_MS).toInt()) { frame() }

        fun pixels() = test.onAllNodes(isRoot()).onLast().captureToImage().toPixelMap()

        /** Ends while the spring still runs, the moment a field focused on show brings the keyboard. */
        fun riseUntilItLooksDone(restTop: Float) {
            repeat((SETTLE_MS / FRAME_MS).toInt()) {
                frame()
                if (abs(top - restTop) <= NEARLY_RISEN_PX) return
            }
            error("the sheet never reached $restTop: $top")
        }
    }

    private fun sheet(content: Dp, padding: (WindowInsets) -> Modifier = { Modifier }, check: Sheet.() -> Unit) = runComposeUiTest {
        val keyboard = SlidingKeyboard()
        val sheet = Sheet(this, keyboard, content)
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(motionScheme = MotionScheme.expressive()) {
                CompositionLocalProvider(LocalKeyboardInsets provides keyboard.insets) {
                    WithRunner {
                        FresenceSheet(onDismiss = {}, withKeyboard = true) {
                            sheet.window = LocalWindowInfo.current.containerSize.height
                            Box(
                                Modifier.fillMaxWidth().onGloballyPositioned {
                                    sheet.top = it.boundsInWindow().top
                                    sheet.bottom = it.boundsInWindow().bottom
                                }.then(padding(keyboard.insets.now)).height(sheet.content),
                            )
                        }
                    }
                }
            }
        }
        sheet.check()
    }

    @Test
    fun aSheetStillOpeningRisesWithTheKeyboardInsteadOfWaitingUnderIt() {
        var restTop = 0f
        sheet(content = 200.dp) {
            settle()
            restTop = top
        }
        sheet(content = 200.dp) {
            riseUntilItLooksDone(restTop)
            assertTrue(top > restTop, "the show spring had already ended when the keyboard arrived: $top, rest $restTop")
            val slide = window * 2 / 5
            val covered = mutableListOf<String>()
            slide(slide) { step ->
                val under = bottom - (window - slide * step / SLIDE_FRAMES)
                if (under > SLACK_PX) covered += "frame $step: $under px under the keyboard"
            }
            assertTrue(covered.isEmpty(), covered.joinToString("\n"))
        }
    }

    @Test
    fun aSheetWhoseContentShrinksWhileItOpensLeavesNoGapAboveTheKeyboard() {
        var restTop = 0f
        var surface = Color.Unspecified
        sheet(content = TALL) {
            settle()
            restTop = top
            val rest = pixels()
            surface = rest[rest.width / 2, ((top + bottom) / 2).toInt()]
            assertNotEquals(rest[rest.width / 2, (top / 2).toInt()], surface, "the sheet cannot be told from the scrim")
        }
        sheet(content = TALL) {
            riseUntilItLooksDone(restTop)
            val slide = window * 2 / 5
            var highest = 0f
            val gaps = (1..SLIDE_FRAMES * 2).mapNotNull { step ->
                val moving = minOf(step, SLIDE_FRAMES)
                content = lerp(TALL, SHORT, moving.toFloat() / SLIDE_FRAMES)
                val height = slide * moving / SLIDE_FRAMES
                show(height, rest = slide)
                val above = window - height - bottom
                highest = maxOf(highest, above)
                val shown = pixels()
                val pixel = shown[shown.width / 2, window - height - PROBE_PX]
                "frame $step: $pixel above the keyboard, the content ends $above px over it".takeIf { pixel != surface }
            }
            assertTrue(highest > SLACK_PX, "the content never stood over its place, the test cannot tell: $highest px")
            assertTrue(gaps.isEmpty(), gaps.joinToString("\n"))
        }
    }

    private fun Sheet.largestStep(frames: () -> Unit): Float {
        val tops = mutableListOf(top)
        onFrame = { tops += top }
        frames()
        settle()
        onFrame = {}
        return tops.zipWithNext { a, b -> abs(b - a) }.max()
    }

    @Test
    fun aSheetDoesNotJumpToAKeyboardReportedOpenAFrameBeforeItSlidesIn() = sheet(content = 200.dp) {
        settle()
        val rest = top
        val slide = window * 2 / 5
        val step = largestStep {
            show(slide)
            show(0, rest = slide)
            slide(slide)
        }
        assertTrue(step <= slide / SLIDE_FRAMES + SLACK_PX, "the sheet jumped $step px in a frame, the keyboard slides by ${slide / SLIDE_FRAMES}")
        assertTrue(abs(rest - slide - top) <= SLACK_PX, "the sheet ended at $top, not $slide px over $rest")
    }

    @Test
    fun aSheetDoesNotJumpWhenTheKeyboardEndsLowerThanItSlidTo() = sheet(content = 200.dp) {
        settle()
        val rest = top
        val slide = window * 2 / 5
        val lower = slide * 7 / 8
        val step = largestStep {
            slide(slide)
            show(lower)
        }
        assertTrue(step <= slide / SLIDE_FRAMES + SLACK_PX, "the sheet jumped $step px in a frame, the keyboard slides by ${slide / SLIDE_FRAMES}")
        assertTrue(abs(rest - lower - top) <= SLACK_PX, "the sheet ended at $top, not $lower px over $rest")
    }

    @Test
    fun aSheetDoesNotRiseOverTheHeightTheKeyboardLastStoodAt() = sheet(content = 200.dp) {
        settle()
        val rest = top
        val slide = window * 2 / 5
        val lower = slide * 7 / 8
        show(lower)
        settle()
        slide(0)
        settle()
        var highest = rest
        onFrame = { highest = minOf(highest, top) }
        slide(slide)
        show(lower)
        settle()
        assertTrue(rest - lower - highest <= SLACK_PX, "the sheet rose ${rest - lower - highest} px too high and came back down")
        assertTrue(abs(rest - lower - top) <= SLACK_PX, "the sheet ended at $top, not $lower px over $rest")
    }

    @Test
    fun aSheetReachesAKeyboardTallerThanTheOneBefore() = sheet(content = 200.dp) {
        settle()
        val rest = top
        val slide = window * 2 / 5
        show(slide * 7 / 8)
        settle()
        slide(0)
        settle()
        val step = largestStep { slide(slide) }
        assertTrue(step <= slide / SLIDE_FRAMES + SLACK_PX, "the sheet jumped $step px in a frame, the keyboard slides by ${slide / SLIDE_FRAMES}")
        assertTrue(abs(rest - slide - top) <= SLACK_PX, "the sheet ended at $top, not $slide px over $rest")
    }

    @Test
    fun aSheetWithNoRoomToMoveWholeShrinksAboveTheKeyboard() = sheet(content = 500.dp) {
        settle()
        val rest = top
        val slide = window * 2 / 5
        slide(slide)
        settle()
        assertTrue(top in 0f..<rest, "the sheet did not move up: $rest to $top of $window")
        assertTrue(bottom <= window - slide + SLACK_PX, "its content ends at $bottom, the keyboard starts at ${window - slide}")
        slide(0)
        settle()
        assertTrue(abs(top - rest) <= SLACK_PX, "the sheet did not return: $rest, now $top")
    }

    @Test
    fun aKeyboardPaddingInsideTheSheetDoesNotCountTheKeyboardTwice() = sheet(content = 200.dp, padding = { Modifier.windowInsetsPadding(it) }) {
        settle()
        val height = bottom - top
        show(window * 2 / 5)
        settle()
        assertTrue(bottom - top == height, "the content grew by the keyboard it is already above: $height to ${bottom - top}")
    }
}
