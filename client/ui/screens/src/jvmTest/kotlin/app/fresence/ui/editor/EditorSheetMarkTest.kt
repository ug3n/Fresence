package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.SheetMarkProbe
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.dropOwnWeatherTiles
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.room.composedFrames
import app.fresence.uikit.FrameAction
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.framesRequested
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.TextTile
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val StepsWithAPanelTallerThanTheSheet = WireWidget(measure = MeasureTile(ref = ElementRef(element = "steps"))).at(col = 0, row = 0)

@OptIn(ExperimentalTestApi::class)
class EditorSheetMarkTest : MainClockTest() {
    private val probe = SheetMarkProbe(FrameAction.EDITOR_SHEET)

    private fun runBare(block: ComposeUiTest.() -> Unit) = runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) { block() }

    @OptIn(InternalComposeTracingApi::class)
    private fun minuteTick(sheetOpen: Boolean) = runBare {
        val start = Instant.parse("2026-09-30T09:00:00Z")
        val zone = TimeZone.currentSystemDefault()
        val before = start.toLocalDateTime(zone).time.toString().take(5)
        val after = (start + 1.minutes).toLocalDateTime(zone).time.toString().take(5)
        val ticker = mutableStateOf(start)
        val agent = SampleAgent(DemoClock(start))
        runBlocking {
            agent.editAccount(null) { content ->
                val layout = Layout(
                    row = listOf(Clock1.at(col = 0, row = 0, cols = 4).copy(forms = listOf(fresence.content.v1.Form.FORM_CLOCK))),
                    detail = listOf(fresence.content.v1.Widget(place = fresence.content.v1.Place(cols = 2, rows = 1), text = TextTile(text = "Steady"))),
                )
                content.copy(main_card = content.main_card!!.copy(layout = layout))
            }
        }
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            val state = remember { closing(EditorState(agent, TestPlatform.builtinSources, null)) }
            TileTime(ticker, LocalMinute provides rememberMinute(ticker), LocalRunner provides runner) {
                MaterialTheme { CardEditor(state, TestPlatform, onBack = {}) }
            }
        }
        mainClock.advanceTimeBy(HOVER_MS)
        if (sheetOpen) openSheet()
        onNodeWithText(before).assertExists()
        onAllNodesWithText("Steady").onFirst().assertExists()
        val composed = mutableListOf<String>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith("app.fresence.")) composed += info.substringBefore(" (").substringAfterLast('.')
            }
            override fun traceEventEnd() {}
        })
        try {
            ticker.value = start + 1.minutes
            mainClock.advanceTimeBy(HOVER_MS)
        } finally {
            Composer.setTracer(null)
        }
        onNodeWithText(after).assertExists()
        onAllNodesWithText("Steady").onFirst().assertExists()
        assertTrue("ClockTile" in composed, "the clock did not recompose: $composed")
        val heavy = setOf("CardEditor", "Editor", "GridEditor", "EditableTile", "WidgetTile", "ValueTile", "EditorSheet", "WidgetPanel")
        assertEquals(emptyList(), composed.filter { it in heavy }, "a minute tick rebuilt the editor or a static tile: $composed")
    }

    @Test
    fun aMinuteTickRecomposesOnlyTimeTilesInTheEditor() = minuteTick(sheetOpen = false)

    @Test
    fun aMinuteTickRecomposesOnlyTimeTilesWithAnOpenSheet() = minuteTick(sheetOpen = true)

    @Test
    fun aMinuteTickInTheSampleEditorKeepsStaticTileContent() = runBare {
        val start = Instant.parse("2026-09-30T09:00:00Z")
        val ticker = mutableStateOf(start)
        val agent = SampleAgent(DemoClock(start))
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            val state = remember { closing(EditorState(agent, TestPlatform.builtinSources, null)) }
            TileTime(ticker, LocalMinute provides rememberMinute(ticker), LocalRunner provides runner) {
                MaterialTheme { CardEditor(state, TestPlatform, onBack = {}) }
            }
        }
        mainClock.advanceTimeBy(20_000)
        val runs = composedFrames(20) { frame -> if (frame == 0) ticker.value = start + 1.minutes }
        val heavy = setOf("CardEditor", "Editor", "GridEditor", "WidgetTile", "WeatherTile", "SkyTile", "MediaTile", "PlayerTitles")
        heavy.forEach { name -> assertEquals(emptyList(), runs.framesComposing(name), "$name recomposed on the minute") }
    }

    private fun ComposeUiTest.handleTop(): Float =
        onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: SHEET_WINDOW_HEIGHT.toFloat()

    private fun ComposeUiTest.frames(count: Int) = repeat(count) {
        mainClock.advanceTimeByFrame()
        probe.frame(handleTop())
    }

    private fun ComposeUiTest.edited(test: ComposeUiTest.() -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(StepsWithAPanelTallerThanTheSheet)) }
        mainClock.autoAdvance = false
        showEditor(agent, marks = probe.marks)
        test()
    }

    private fun ComposeUiTest.openSheet() {
        onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        frames(SETTLE_FRAMES)
    }

    private fun ComposeUiTest.pull(dy: Float, release: Boolean) {
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(handle) }
        repeat(PULL_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, dy / PULL_STEPS)) }
            frames(1)
        }
        if (release) onRoot().performTouchInput { up() }
        frames(SETTLE_FRAMES)
    }

    @Test
    fun aSheetAtRestEmitsNoMark() = runBare {
        edited {
            frames(SETTLE_FRAMES)
            probe.assertQuiet()
            openSheet()
            probe.restart()
            frames(SETTLE_FRAMES)
            probe.assertQuiet()
        }
    }

    @Test
    fun theRiseOfTheSheetIsMarkedFromItsFirstMovingFrameToRest() = runBare {
        edited {
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            frames(SETTLE_FRAMES)
            probe.assertBracketsTheMove()
        }
    }

    @Test
    fun theRiseArrivesWithAStepSmallerThanOnePixel() = runBare {
        edited {
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            val tops = List(SETTLE_FRAMES) {
                mainClock.advanceTimeByFrame()
                handleTop()
            }
            val steps = tops.zipWithNext { a, b -> kotlin.math.abs(a - b) }.filter { it > 0f }
            assertTrue(steps.isNotEmpty(), "the sheet never rose")
            assertTrue(steps.last() < 1f, "the rise arrived with a ${steps.last()} px step")
        }
    }

    @Test
    fun aPullUpEndingWithoutAThrowIsMarkedFromTheFirstMovingFrameToRest() = runBare {
        edited {
            openSheet()
            probe.restart()
            pull(-PULL_PX, release = true)
            probe.assertBracketsTheMove()
        }
    }

    @Test
    fun aPullDownIsMarkedFromTheFirstMovingFrameToRest() = runBare {
        edited {
            openSheet()
            probe.restart()
            pull(PULL_PX, release = true)
            probe.assertBracketsTheMove()
        }
    }

    @Test
    fun aListFlickUpClosesItsMarkWhenTheSheetRests() = runBare {
        edited {
            openSheet()
            probe.restart()
            flickListUp()
            frames(SETTLE_FRAMES)
            probe.assertBracketsTheMove()
        }
    }

    @Test
    fun anOpenSheetRequestsNoFrameAtRestOrAfterAListFlick() = runBare {
        edited {
            openSheet()
            assertNoFrameRequested()
            flickListUp()
            frames(SETTLE_FRAMES)
            assertNoFrameRequested()
        }
    }

    private fun ComposeUiTest.showSampleEditor(sky: Boolean = true) {
        mainClock.autoAdvance = false
        val agent = SampleAgent(DemoClock())
        if (!sky) runBlocking { agent.dropOwnWeatherTiles() }
        showEditor(agent)
        mainClock.advanceTimeBy(VISIBILITY_MS)
    }

    @Test
    fun aTileSkyRequestsFramesWhileTheSheetRestsWithinTheLimit() = runBare {
        showSampleEditor()
        openSheet()
        assertTrue(framesRequested(PROBE_WINDOW_MS) > 0, "no tile moves in the sample editor, the probe proves nothing")
    }

    @Test
    fun aRestingEditorSheetRequestsNoFrameAfterTheAnimationLimit() = runBare {
        showSampleEditor(sky = false)
        openSheet()
        mainClock.advanceTimeBy((DefaultAnimationLimit + PAST_LIMIT).inWholeMilliseconds)
        assertEquals(0, framesRequested(PROBE_WINDOW_MS), "the resting sheet still requests frames past the limit")
    }

    @Test
    fun aTileSkyKeepsMovingPastTheAnimationLimitAndAfterAListFlick() = runBare {
        showSampleEditor()
        openSheet()
        mainClock.advanceTimeBy(5.seconds.inWholeMilliseconds)
        flickListUp()
        frames(SETTLE_FRAMES)
        assertTrue(framesRequested(PROBE_WINDOW_MS) > 0, "the sky did not resume after the list flick")
        mainClock.advanceTimeBy((DefaultAnimationLimit + PAST_LIMIT).inWholeMilliseconds)
        assertTrue(framesRequested(PROBE_WINDOW_MS) > 0, "the sky stopped at the animation limit")
    }

    private fun ComposeUiTest.flickListUp() {
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(handle + Offset(0f, 80f)) }
        repeat(PULL_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, -20f)) }
            frames(1)
        }
        onRoot().performTouchInput { up() }
    }

    private fun ComposeUiTest.assertNoFrameRequested() = assertEquals(0, framesRequested(REST_WINDOW_MS), "an open sheet at rest requested frames")

    private companion object {
        const val SETTLE_FRAMES = 90
        const val PULL_STEPS = 6
        const val PULL_PX = 120f
        const val REST_WINDOW_MS = 4_800L
        const val PROBE_WINDOW_MS = 2_000L
        const val VISIBILITY_MS = 2_000L
        val PAST_LIMIT = 2.seconds
    }
}
