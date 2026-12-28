package app.fresence.ui.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.feedback.marked
import app.fresence.uikit.FRAME_SCREEN
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.MarkMovement
import app.fresence.uikit.MotionLead
import app.fresence.uikit.MotionLog
import app.fresence.uikit.MotionProgress
import app.fresence.uikit.MotionSamples
import app.fresence.uikit.now
import app.fresence.uikit.position
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberPageMarks
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class FrameMarksTest {
    private val marked = mutableMapOf<String, String?>()
    private val marks = FrameMarks { key, value -> marked[key] = value }

    @Test
    fun `counts follow the number of marked elements`() {
        marks.change(FrameCount.TILES, 1)
        marks.change(FrameCount.TILES, 1)
        marks.change(FrameCount.TILES, -1)
        assertEquals("1", marked["tiles"])
    }

    @Test
    fun `a count never goes below zero`() {
        marks.change(FrameCount.EXPANDED_CARDS, -1)
        assertEquals("0", marked["expanded_cards"])
    }

    @Test
    fun `counts do not affect each other`() {
        marks.change(FrameCount.TILES, 4)
        marks.change(FrameCount.ANIMATED_TILES, 1)
        assertEquals("4", marked["tiles"])
        assertEquals("1", marked["animated_tiles"])
    }

    @Test
    fun `actions in progress are listed together and cleared when all end`() {
        marks.change(FrameAction.SCROLL, 1)
        marks.change(FrameAction.CARD_TOGGLE, 1)
        assertEquals("scroll+card_toggle", marked["action"])
        marks.change(FrameAction.SCROLL, -1)
        assertEquals("card_toggle", marked["action"])
        marks.change(FrameAction.CARD_TOGGLE, -1)
        assertNull(marked["action"])
    }

    @Test
    fun `two cards swiping count as one action until both stop`() {
        marks.change(FrameAction.DEVICE_SWIPE, 1)
        marks.change(FrameAction.DEVICE_SWIPE, 1)
        marks.change(FrameAction.DEVICE_SWIPE, -1)
        assertEquals("device_swipe", marked["action"])
    }

    @Test
    fun `the screen is reported once per change`() {
        val screens = mutableListOf<String?>()
        val counting = FrameMarks { key, value -> if (key == FRAME_SCREEN) screens += value }
        counting.enter("home")
        counting.enter("home")
        counting.leave("home")
        counting.enter("settings")
        counting.leave("home")
        assertEquals(listOf<String?>("home", "settings"), screens)
    }

    @Test
    fun `a page over the screen is named while it is shown and the screen again after`() {
        val screens = mutableListOf<String?>()
        val counting = FrameMarks { key, value -> if (key == FRAME_SCREEN) screens += value }
        counting.enter("home")
        counting.enter("shared")
        counting.leave("shared")
        assertEquals(listOf<String?>("home", "shared", "home"), screens)
    }

    @Test
    fun `a page left after the screen changed does not bring the old screen back`() {
        val screens = mutableListOf<String?>()
        val counting = FrameMarks { key, value -> if (key == FRAME_SCREEN) screens += value }
        counting.enter("home")
        counting.enter("shared")
        counting.enter("settings")
        counting.leave("home")
        counting.leave("shared")
        assertEquals(listOf<String?>("home", "shared", "settings"), screens)
    }

    @Test
    fun `movement is marked while the position changes and a quiet time after the last change`() = runComposeUiTest {
        val position = mutableFloatStateOf(0f)
        setContent {
            CompositionLocalProvider(LocalFrameMarks provides marks) { MarkMovement(FrameAction.SHEET) { position.floatValue } }
        }
        waitForIdle()
        assertNull(marked["action"])
        position.floatValue = 10f
        mainClock.advanceTimeBy(40)
        assertEquals("sheet", marked["action"])
        position.floatValue = 20f
        mainClock.advanceTimeBy(40)
        assertEquals("sheet", marked["action"])
        mainClock.advanceTimeBy(500)
        assertNull(marked["action"])
    }

    @Test
    fun `a new minute waits until nothing moves`() = runComposeUiTest {
        val start = Instant.fromEpochSeconds(0)
        val ticker = mutableStateOf(start)
        lateinit var minute: State<Instant>
        setContent { minute = rememberMinute(ticker, marks) }
        waitForIdle()

        marks.change(FrameAction.SCROLL, 1)
        ticker.value = start + 60.seconds
        waitForIdle()
        assertEquals(start, minute.value)

        marks.change(FrameAction.SCROLL, -1)
        ticker.value = start + 61.seconds
        waitForIdle()
        assertEquals(start + 60.seconds, minute.value)
    }

    @Test
    fun `a motion that never ends does not stop the clock`() = runComposeUiTest {
        val start = Instant.fromEpochSeconds(0)
        val ticker = mutableStateOf(start)
        lateinit var minute: State<Instant>
        setContent { minute = rememberMinute(ticker, marks) }
        waitForIdle()

        marks.change(FrameAction.SCROLL, 1)
        ticker.value = start + 70.seconds
        waitForIdle()

        assertEquals(start + 60.seconds, minute.value)
    }

    @Test
    fun `samples keep the first frame, each change and the first still frame after a change`() {
        val samples = MotionSamples()
        listOf(0f, 0f, 0.2f, 0.5f, 0.5f, 0.5f, 0.7f, 0.7f).forEachIndexed { frame, value -> samples.record(frame * 8L, value, 1f) }
        assertEquals(listOf(0f, 0.2f, 0.5f, 0.5f, 0.7f, 0.7f), samples.values.copyOf(samples.size).toList())
        assertEquals(listOf(0L, 16L, 24L, 32L, 48L, 56L), samples.frameNanos.copyOf(samples.size).toList())
    }

    @Test
    fun `a new target is a sample even when the value holds`() {
        val samples = MotionSamples()
        samples.record(0, 0.5f, 1f)
        samples.record(8, 0.5f, 0f)
        assertEquals(listOf(1f, 0f), samples.targets.copyOf(samples.size).toList())
    }

    @Test
    fun `a moved pose is a sample even when the value and target hold`() {
        val samples = MotionSamples()
        samples.record(0, 0.5f, 1f, Rect(0f, 100f, 400f, 500f))
        samples.record(8, 0.5f, 1f, Rect(0f, 90f, 400f, 490f))
        samples.record(16, 0.5f, 1f, Rect(0f, 90f, 400f, 490f))
        samples.record(24, 0.5f, 1f, Rect(0f, 90f, 400f, 490f))
        assertEquals(listOf(0L, 8L, 16L), samples.frameNanos.copyOf(samples.size).toList())
    }

    @Test
    fun `a sample line carries the drawn rect only when there is one`() {
        val samples = MotionSamples()
        samples.record(5, 0.25f, 1f, Rect(1.5f, 2f, 3f, 4f))
        samples.record(13, 0.5f, 1f)
        assertEquals(
            listOf(
                "episode action=media_flight samples=2 overflow=0",
                "sample action=media_flight at=5 value=0.25 target=1.0 rect=1.5,2.0,3.0,4.0",
                "sample action=media_flight at=13 value=0.5 target=1.0",
            ),
            samples.logLines(FrameAction.MEDIA_FLIGHT),
        )
    }

    @Test
    fun `a copy keeps its lines after the samples are cleared for the next episode`() {
        val samples = MotionSamples()
        samples.record(5, 0.25f, 1f, Rect(1f, 2f, 3f, 4f))
        val copy = samples.copy()
        samples.clear()
        samples.record(9, 0.75f, 0f)
        assertEquals("sample action=sheet at=5 value=0.25 target=1.0 rect=1.0,2.0,3.0,4.0", copy.logLines(FrameAction.SHEET)[1])
    }

    @Test
    fun `a full buffer counts what it drops`() {
        val samples = MotionSamples(capacity = 2)
        listOf(0f, 0.1f, 0.2f, 0.3f).forEachIndexed { frame, value -> samples.record(frame.toLong(), value, 1f) }
        assertEquals(2, samples.size)
        assertEquals(2, samples.overflow)
    }

    @Test
    fun `an action with a progress reader writes its frames once when it ends`() = runComposeUiTest {
        val written = mutableListOf<Pair<FrameAction, List<Float>>>()
        val progress = TestProgress()
        var active by mutableStateOf(false)
        FrameMarks.motionLog = MotionLog { action, samples -> written += action to samples.values.copyOf(samples.size).toList() }
        try {
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalFrameMarks provides marks) {
                    MarkFrames(FrameAction.ROUTE_PUSH, progress) { active }
                    MarkFrames(FrameAction.SHEET) { active }
                }
            }
            mainClock.advanceTimeByFrame()
            active = true
            repeat(3) { mainClock.advanceTimeByFrame() }
            listOf(0.25f, 0.5f, 1f).forEach {
                progress.now = it
                mainClock.advanceTimeByFrame()
                assertEquals(emptyList(), written)
            }
            active = false
            repeat(6) { mainClock.advanceTimeByFrame() }
        } finally {
            FrameMarks.motionLog = null
        }
        assertEquals(listOf(FrameAction.ROUTE_PUSH to listOf(0f, 0.25f, 0.5f, 1f, 1f)), written)
    }

    @Test
    fun `a page forwards its changes while shown and moves its net counts on a flip`() {
        val page = marks.page(shown = true)
        page.change(FrameCount.TILES, 3)
        page.change(FrameAction.SCROLL, 1)
        marks.change(FrameCount.TILES, 1)
        assertEquals("4", marked["tiles"])
        assertEquals("scroll", marked["action"])
        page.show(false)
        assertEquals("1", marked["tiles"])
        assertNull(marked["action"])
        page.change(FrameCount.TILES, -1)
        page.change(FrameCount.ANIMATED_TILES, 2)
        assertEquals("1", marked["tiles"])
        assertEquals("0", marked["animated_tiles"])
        page.show(true)
        assertEquals("3", marked["tiles"])
        assertEquals("2", marked["animated_tiles"])
        assertEquals("scroll", marked["action"])
    }

    @Test
    fun `a hidden page names no screen and names it again when shown`() {
        val screens = mutableListOf<String?>()
        val counting = FrameMarks { key, value -> if (key == FRAME_SCREEN) screens += value }
        counting.enter("home")
        val page = counting.page(shown = false)
        page.enter("room")
        page.show(true)
        page.show(false)
        assertEquals(listOf<String?>("home", "room", "home"), screens)
    }

    @Test
    fun `a page flip neither recomposes nor restarts the marks inside it`() = runComposeUiTest {
        val shown = mutableStateOf(true)
        var composed = 0
        var started = 0
        setContent {
            CompositionLocalProvider(LocalFrameMarks provides marks) {
                CompositionLocalProvider(LocalFrameMarks provides rememberPageMarks { shown.value }) {
                    composed++
                    MarkFrames(FrameCount.TILES)
                    MarkFrames(FrameAction.SCROLL) { true.also { started++ } }
                }
            }
        }
        waitForIdle()
        assertEquals("1", marked["tiles"])
        assertEquals("scroll", marked["action"])
        repeat(2) {
            shown.value = false
            waitForIdle()
            assertEquals("0", marked["tiles"])
            assertNull(marked["action"])
            shown.value = true
            waitForIdle()
            assertEquals("1", marked["tiles"])
            assertEquals("scroll", marked["action"])
        }
        assertEquals(1, composed)
        assertEquals(1, started)
    }

    @Test
    fun `counts start at zero`() {
        assertEquals("0", marked["tiles"])
        assertEquals("0", marked["expanded_cards"])
        assertEquals("0", marked["animated_tiles"])
    }

    @Test
    fun `a move that drew its first step in the frame that started it logs that frame before the next ones`() = runComposeUiTest {
        val written = mutableListOf<List<Pair<Long, Float>>>()
        val progress = TestProgress()
        var active by mutableStateOf(false)
        FrameMarks.motionLog = MotionLog { _, samples -> written += (0 until samples.size).map { samples.frameNanos[it] to samples.values[it] } }
        try {
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalFrameMarks provides marks) {
                    MarkFrames(FrameAction.STICKER_PILE, progress) { active }
                }
            }
            mainClock.advanceTimeByFrame()
            progress.now = 0.01f
            progress.started = MotionLead(TAP_FRAME, 0f, 0.01f)
            active = true
            mainClock.advanceTimeByFrame()
            progress.now = 0.2f
            mainClock.advanceTimeByFrame()
            progress.now = 1f
            mainClock.advanceTimeByFrame()
            active = false
            repeat(6) { mainClock.advanceTimeByFrame() }
        } finally {
            FrameMarks.motionLog = null
        }
        val episode = written.single()
        assertEquals(listOf(TAP_FRAME to 0f, TAP_FRAME to 0.01f), episode.take(2), "the tap frame is not the first change: $episode")
        assertTrue(episode.drop(2).all { it.first > TAP_FRAME }, "frames after the tap frame are not after it: $episode")
        assertEquals(listOf(0f, 0.01f, 0.2f, 1f), episode.map { it.second }.distinct())
    }

    private class TestProgress : MotionProgress {
        var now by mutableFloatStateOf(0f)
        var started: MotionLead? = null
        override val value get() = now
        override val target get() = 1f
        override val lead get() = started
    }

    private companion object {
        const val TAP_FRAME = 1L
    }
}
