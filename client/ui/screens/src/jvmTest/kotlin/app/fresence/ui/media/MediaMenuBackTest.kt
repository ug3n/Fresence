package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.MEDIA_MENU_BACK_DEPTH
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.uikit.BackHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val FAB_LABEL = "Photos and clips"
private const val POSTS_LABEL = "Your posts"
private const val ROW_TEXT = "h left"
private const val GROW_FROM_Y = 0.3f
private const val SLACK_PX = 1f
private const val SETTLE_FRAMES = 90
private val PHONES = listOf("23021RAAEG", "PJZ110")

@OptIn(ExperimentalTestApi::class)
class MediaMenuBackTest : MainClockTest() {
    private class Rig : AutoCloseable {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val post = closing(PostState(agent, Sample.friends, clock, null))
        val outbox = closing(OutboxState(agent))
        val back = TestBack()
        var pageBacks = 0
        var full = 0f

        override fun close() = scope.cancel()
    }

    private fun ComposeUiTest.host(rig: Rig, settled: Boolean = true) {
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(rig.back)
                onDispose { dispatcher.removeInput(rig.back) }
            }
            MaterialTheme {
                TileTime(rig.clock.now()) {
                    WithRunner {
                        BackHandler { rig.pageBacks++ }
                        Box(Modifier.size(400.dp, 800.dp)) {
                            PostLayer(rig.post, rig.outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
            }
        }
        waitForIdle()
        if (settled) {
            onNodeWithContentDescription(FAB_LABEL).performClick()
            waitForIdle()
            mainClock.autoAdvance = false
            rig.full = menuHeight()
        } else {
            mainClock.autoAdvance = false
            onNodeWithContentDescription(FAB_LABEL).performClick()
        }
    }

    private fun ComposeUiTest.menuShown() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.menuHeight(): Float {
        val tile = onAllNodesWithContentDescription(POSTS_LABEL, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        return (tile ?: onAllNodesWithText(ROW_TEXT, substring = true, useUnmergedTree = true).fetchSemanticsNodes().first()).boundsInRoot.height
    }

    private fun ComposeUiTest.frame(): Float? {
        mainClock.advanceTimeByFrame()
        return if (menuShown()) menuHeight() else null
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String, skipStart: Boolean = false, atCommit: (Float?) -> Unit = {}): MutableList<Float> {
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        BackFixture.load("$phone/handler-$kind").events.drop(if (skipStart) 1 else 0).forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        val frames = mutableListOf<Float>()
        groups.forEachIndexed { at, group ->
            group.forEach {
                if (it.phase == BackFixture.Phase.COMPLETED) atCommit(if (menuShown()) menuHeight() else null)
                runOnIdle { rig.back.dispatch(it) }
            }
            frame()?.let { frames += it }
            val next = groups.getOrNull(at + 1)
            val gap = if (next == null) 0 else ((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1
            repeat(gap) { frame()?.let { frames += it } }
        }
        return frames
    }

    private fun Rig.deepest() = full * (1f - (1f - GROW_FROM_Y) * MEDIA_MENU_BACK_DEPTH)

    @Test
    fun commitShrinksThePartialPoseThenClosesFromItIntoTheFab() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runEagerOnMainClock {
                    Rig().use { rig ->
                        host(rig)
                        var released: Float? = null
                        val during = play(rig, phone, kind) { released = it }
                        assertTrue(during.all { it >= rig.deepest() - SLACK_PX }, "$phone/$kind shrank past the partial pose: ${during.min()} of ${rig.full}")
                        if (kind == "commit") assertTrue(during.min() < rig.full - SLACK_PX, "$phone/$kind did not preview")
                        val after = mutableListOf<Float>()
                        repeat(SETTLE_FRAMES) { frame()?.let { after += it } }
                        val trace = listOfNotNull(released) + after
                        assertTrue(trace.zipWithNext().all { (a, b) -> b <= a + SLACK_PX }, "$phone/$kind grew back during the close: $trace")
                        assertTrue(trace.zipWithNext().all { (a, b) -> a - b < rig.full / 4 }, "$phone/$kind jumped at release: $trace")
                        assertFalse(menuShown(), "$phone/$kind left the menu mounted")
                        assertEquals(0, rig.pageBacks)

                        onNodeWithContentDescription(FAB_LABEL).performClick()
                        repeat(SETTLE_FRAMES) { frame() }
                        assertEquals(rig.full, menuHeight(), SLACK_PX, "$phone/$kind menu did not open again")
                    }
                }
            }
        }
    }

    @Test
    fun cancelsReturnTheMenuToRestAndKeepItOpen() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runEagerOnMainClock {
                    Rig().use { rig ->
                        host(rig)
                        val frames = play(rig, phone, kind)
                        repeat(SETTLE_FRAMES) { frame()?.let { frames += it } }
                        assertTrue(frames.all { it >= rig.deepest() - SLACK_PX }, "$phone/$kind shrank past the partial pose")
                        assertTrue(frames.all { it <= rig.full + SLACK_PX }, "$phone/$kind overshot rest: ${frames.max()} of ${rig.full}")
                        if (kind == "cancel-late") assertTrue(frames.min() < rig.full - SLACK_PX, "$phone/$kind did not preview")
                        assertTrue(menuShown())
                        assertEquals(rig.full, menuHeight(), SLACK_PX)
                        assertEquals(0, rig.pageBacks)

                        runOnIdle { rig.back.back() }
                        repeat(SETTLE_FRAMES) { frame() }
                        assertFalse(menuShown(), "$phone/$kind back after the cancel did not close")
                    }
                }
            }
        }
    }

    @Test
    fun aSwipeDuringTheOpenTakesTheDrawnPoseAndCancelEndsOpen() {
        for (phone in PHONES) {
            runEagerOnMainClock {
                Rig().use { rig ->
                    host(rig, settled = false)
                    repeat(4) { frame() }
                    val before = menuHeight()
                    val start = BackFixture.load("$phone/handler-cancel-late").events.first()
                    runOnIdle { rig.back.dispatch(start) }
                    val taken = checkNotNull(frame()) { "$phone the menu left at take" }
                    play(rig, phone, "cancel-late", skipStart = true)
                    repeat(SETTLE_FRAMES) { frame() }
                    val full = menuHeight()
                    assertTrue(abs(taken - before) < full / 4, "$phone jumped at take: $before to $taken of $full")
                    assertTrue(before < full - SLACK_PX, "$phone the open had ended before the swipe")
                    assertEquals(0, rig.pageBacks)
                    assertTrue(menuShown())
                }
            }
        }
    }

    @Test
    fun backOnThePostsStepClosesItOnReleaseWithNoMoveOfTheMenu() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "cancel-late")) {
                runEagerOnMainClock {
                    Rig().use { rig ->
                        host(rig)
                        val menuTop = surfaceTop()
                        runOnIdle { rig.post.openPosts() }
                        repeat(SETTLE_FRAMES) { frame() }
                        val listTop = surfaceTop()
                        val list = menuHeight()
                        var released = Float.NaN
                        val heights = play(rig, phone, kind) { released = surfaceTop() }
                        val held = if (kind == "commit") heights.dropLast(1) else heights
                        assertTrue(held.all { abs(it - list) <= SLACK_PX }, "$phone/$kind the menu moved under the posts step: $heights")
                        if (kind == "commit") assertEquals(listTop, released, SLACK_PX)
                        assertEquals(kind == "cancel-late", rig.post.ui.postsOpen, "$phone/$kind")
                        repeat(SETTLE_FRAMES) { frame() }
                        assertTrue(menuShown(), "$phone/$kind closed the menu with the step")
                        assertEquals(if (kind == "commit") menuTop else listTop, surfaceTop(), SLACK_PX)
                        assertEquals(0, rig.pageBacks)
                    }
                }
            }
        }
    }

    @Test
    fun aScrimTapStillClosesTheMenu() = runEagerOnMainClock {
        Rig().use { rig ->
            host(rig)
            onRoot().performTouchInput { click(Offset(10f, 10f)) }
            repeat(SETTLE_FRAMES) { frame() }
            assertFalse(menuShown())
            assertEquals(0, rig.pageBacks)
        }
    }

    private fun ComposeUiTest.surfaceTop() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top
}
