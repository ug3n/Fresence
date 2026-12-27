@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.back
import app.fresence.ui.model.RoomItem
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.BackHandler
import app.fresence.uikit.RestCheck
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.chaos
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import kotlin.random.nextInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PANEL_SEED = 20261123
private const val PANEL_CANCEL_SEED = 20261215
private const val PANEL_CANCEL_INPUTS = 120
private const val CANCELLED_TITLE_TOUCH = 5
private const val CANCELLED_PANEL_TOUCH = 6
private const val CANCELLED_INPUTS = 2
private const val MAX_CANCEL_HOLD_FRAMES = 12
private const val PANEL_INPUTS = 150
private const val PANEL_MAX_PAUSE_FRAMES = 30
private const val PANEL_SETTLE_ONE_IN = 3
private const val PANEL_PASS_PX = 1f
private const val PANEL_REST_PX = 0.5f
private const val PANEL_SLOW_FACTOR = 2
private const val PANEL_OPEN_INPUTS = 5
private const val LAST_TITLE_TAP = 1
private const val SCRIM_TAP = 2
private const val BACK_COMMIT = 3
private const val SCRIM_INSET_PX = 4f
private const val WARM_MS = 1500L
private const val PANEL_LEAVE_FRAMES = 120
private const val MIN_FADE_FRAMES = 4

@OptIn(ExperimentalTestApi::class)
class RoomPanelChaosTest {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private class Rig {
        val input = TestBack()
        val owner = Owner()
        val panel = RoomPanelHost()
        var pageBacks = 0
        var closes = 0
        var opens = 0
        var selects = 0
    }

    private fun ComposeUiTest.host(): Rig {
        mainClock.autoAdvance = false
        val rig = Rig()
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides rig.owner) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(rig.input)
                    onDispose { dispatcher.removeInput(rig.input) }
                }
                BackHandler { rig.pageBacks++ }
                LaunchedEffect(Unit) {
                    snapshotFlow { rig.panel.open }.drop(1).collect { if (it) rig.opens++ else rig.closes++ }
                }
                MaterialTheme {
                    WithRunner {
                        TileTime(clock.now()) {
                            Box {
                                Column {
                                    val menu =
                                        RoomMenu(
                                            listOf(
                                                RoomItem(Sample.friends, "Office", false, false),
                                                RoomItem(Sample.weekend, "Weekend", false, false),
                                            ),
                                            Sample.friends,
                                            {
                                                rig.selects++
                                            },
                                            null,
                                            {},
                                        )
                                    RoomHeader(menu, rig.panel, {})
                                    Box(Modifier.fillMaxWidth().height(400.dp))
                                }
                                RoomPanelLayer(rig.panel)
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(WARM_MS)
        waitForIdle()
        return rig
    }

    private fun ComposeUiTest.panelWidth(): Float? = onAllNodesWithTag(ROOM_PANEL_TAG).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width

    @Test
    fun tapsAndBacksAtRandomFramesOfTheRoomPanelMoveLeaveItOpenOrGoneMatchingTheLastInputAndKeepTheOpenPanelsBackFromThePage() {
        val inputs = twitchyTouches(PANEL_INPUTS)
        runComposeUiTest(testTimeout = twitchyTimeout(inputs * PANEL_SLOW_FACTOR)) { stormPanel(inputs, PANEL_SEED, cancels = false) }
    }

    @Test
    fun touchesOnTheRoomTitleAndPanelCancelledByTheSystemOpenNothingCloseNothingAndLeaveNoPanelMountedAtRest() {
        val inputs = twitchyTouches(PANEL_CANCEL_INPUTS)
        runComposeUiTest(testTimeout = twitchyTimeout(inputs * PANEL_SLOW_FACTOR)) { stormPanel(inputs, PANEL_CANCEL_SEED, cancels = true) }
    }

    @Test
    fun aTapOnTheTitleInAnyFrameOfTheRoomPanelFadeOpensItAgain() = runComposeUiTest {
        val rig = host()
        var fadeFrames = 0
        while (true) {
            onNodeWithTag("room_title").performTouchInput { click() }
            mainClock.advanceTimeBy(WARM_MS)
            waitForIdle()
            onRoot().performTouchInput { click(Offset(center.x, bottom - SCRIM_INSET_PX)) }
            repeat(fadeFrames) { frame() }
            if (panelWidth() == null) break
            assertTrue(!rig.panel.open, "the panel is closing after $fadeFrames frames")
            onNodeWithTag("room_title").performTouchInput { click() }
            assertTrue(rig.panel.open, "a tap on the title $fadeFrames frames into the fade does not open the panel again")
            mainClock.advanceTimeBy(WARM_MS)
            waitForIdle()
            onNodeWithTag("room_title").performTouchInput { click() }
            mainClock.advanceTimeBy(WARM_MS)
            waitForIdle()
            fadeFrames++
        }
        assertTrue(fadeFrames >= MIN_FADE_FRAMES, "the panel left after $fadeFrames frames of its fade")
    }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.stormPanel(inputs: Int, seed: Int, cancels: Boolean) {
        val rig = host()
        onNodeWithTag("room_title").performTouchInput { click() }
        mainClock.advanceTimeBy(WARM_MS)
        waitForIdle()
        val openWidth = checkNotNull(panelWidth()) { "the panel does not open on a tap of the title" }
        onNodeWithTag("room_title").performTouchInput { click() }
        mainClock.advanceTimeBy(WARM_MS)
        waitForIdle()
        assertEquals(null, panelWidth(), "the panel does not leave on a tap of the title")
        var expected = false
        val kinds =
            listOf(
                "title tap",
                "scrim tap",
                "back committed",
                "back cancelled",
                "input on a moving panel",
                "reopened while closing",
                "back on the open panel",
            ) +
                if (cancels) listOf("cancelled title touch", "cancelled panel touch") else emptyList()
        val left = RestCheck("room panel") { if (!rig.panel.open && panelWidth() != null) "mounted ${panelWidth()} wide while closed" else null }
        val run = chaos(seed, inputs, kinds, cancels = cancels, rest = if (cancels) listOf(left) else emptyList()) {
            fun check(width: Float?, what: String) {
                if (width != null) assertTrue(width <= openWidth + PANEL_PASS_PX, "$what: the panel is $width wide, past its open $openWidth")
            }
            val wasOpen = rig.panel.open
            val width = panelWidth()
            if (width != null && abs(width - openWidth) > PANEL_REST_PX) played("input on a moving panel")
            val closesBefore = rig.closes
            val opensBefore = rig.opens
            val pageBacksBefore = rig.pageBacks
            val selectsBefore = rig.selects
            val which = random.nextInt(0 until PANEL_OPEN_INPUTS + if (cancels) CANCELLED_INPUTS else 0)
            when {
                which == CANCELLED_TITLE_TOUCH || which == CANCELLED_PANEL_TOUCH -> {
                    val title = which == CANCELLED_TITLE_TOUCH || width == null
                    played(if (title) "cancelled title touch" else "cancelled panel touch")
                    val node = onNodeWithTag(if (title) "room_title" else ROOM_PANEL_TAG)
                    node.performTouchInput { down(center) }
                    repeat(random.nextInt(0, MAX_CANCEL_HOLD_FRAMES)) { frame() }
                    cancelTouch(node)
                    note("cancelled ${if (title) "title" else "panel"} touch, panel $width wide, open before $wasOpen")
                    if (!title) assertEquals(selectsBefore, rig.selects, "${what()}: a cancelled touch on the panel picked a room")
                    assertEquals(opensBefore, rig.opens, "${what()}: a cancelled touch opened the panel")
                    if (wasOpen) assertTrue(rig.panel.open && rig.closes == closesBefore, "${what()}: a cancelled touch closed the open panel")
                }
                which <= LAST_TITLE_TAP -> {
                    played("title tap")
                    val closing = !wasOpen && width != null
                    if (closing) played("reopened while closing")
                    onNodeWithTag("room_title").performTouchInput { click() }
                    expected = !expected
                    note("title tap, panel $width wide, open before $wasOpen")
                }
                which == SCRIM_TAP -> {
                    played("scrim tap")
                    onRoot().performTouchInput { click(Offset(center.x, bottom - SCRIM_INSET_PX)) }
                    expected = false
                    note("scrim tap, panel $width wide, open before $wasOpen")
                }
                else -> {
                    val commit = which == BACK_COMMIT
                    played(if (commit) "back committed" else "back cancelled")
                    back(rig.input, commit, each = { check(panelWidth(), what()) }) { phase ->
                        if (phase == BackFixture.Phase.COMPLETED && wasOpen) {
                            frame()
                            assertEquals(pageBacksBefore, rig.pageBacks, "${what()}: a back committed on the open panel went to the page under it")
                            played("back on the open panel")
                        }
                    }
                    if (commit) expected = false
                }
            }
            pause(PANEL_MAX_PAUSE_FRAMES) { check(panelWidth(), what()) }
            note("then open ${rig.panel.open}, ${panelWidth()} wide, ${rig.opens - opensBefore} opens, ${rig.closes - closesBefore} closes")
            assertTrue(
                rig.opens - opensBefore <= 1 && rig.closes - closesBefore <= 1,
                "${what()}: ${rig.opens - opensBefore} opens and ${rig.closes - closesBefore} closes for one input",
            )
            val settled = random.nextInt(PANEL_SETTLE_ONE_IN) == 0 &&
                settle({ panelWidth() ?: 0f }, { a, b -> abs(a - b) < PANEL_REST_PX / 10 }, each = { check(panelWidth(), what()) })
            if (settled) {
                assertEquals(expected, rig.panel.open, "${what()}: the last input wants the panel ${if (expected) "open" else "gone"}")
                val rest = panelWidth()
                if (expected) {
                    assertTrue(rest != null && abs(rest - openWidth) <= PANEL_REST_PX, "${what()}: the panel rests $rest wide, not open at $openWidth")
                } else {
                    var leaving = 0
                    while (panelWidth() != null && leaving++ < PANEL_LEAVE_FRAMES) frame()
                    assertEquals(null, panelWidth(), "${what()}: the closed panel is still there after $PANEL_LEAVE_FRAMES frames")
                }
            }
            settled
        }
        mainClock.advanceTimeBy(WARM_MS)
        waitForIdle()
        assertEquals(expected, rig.panel.open, "the last input wants the panel ${if (expected) "open" else "gone"} (seed ${run.seed})")
    }
}
