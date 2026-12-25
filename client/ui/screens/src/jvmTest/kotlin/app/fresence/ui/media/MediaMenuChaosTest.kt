@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.uikit.TapRule
import app.fresence.uikit.chaos
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.random.nextInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val FAB = "Photos and clips"
private const val MENU_SEED = 20261124
private const val MENU_TOUCHES = 150
private const val MENU_MAX_PAUSE_FRAMES = 14
private const val MENU_SETTLE_ONE_IN = 3
private const val MENU_SCRIM_REACH = 60f
private const val MENU_SLOW_FACTOR = 2
private const val SCRIM_CORNER_PX = 10f
private const val MENU_KINDS = 5
private const val MENU_SETTLE_FRAMES = 100

@OptIn(ExperimentalTestApi::class)
class MediaMenuChaosTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun runBare(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runOnMainClock(testTimeout = testTimeout) {
        block()
    }

    private fun ComposeUiTest.host() {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                TileTime(clock.now()) {
                    WithRunner {
                        Box(Modifier.size(400.dp, 800.dp)) { PostLayer(post, outbox, null, BarePlatform(), desktop = false) }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(1500)
        waitForIdle()
    }

    private fun ComposeUiTest.menuShown() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.fabBounds(): Rect = onNodeWithContentDescription(FAB).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.clickable(point: Offset) = SemanticsMatcher("clickable at $point") {
        it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInRoot.contains(point)
    }

    private fun ComposeUiTest.topmostAt(point: Offset): String {
        val hit = onAllNodes(clickable(point)).fetchSemanticsNodes().lastOrNull() ?: return "page"
        return if (hit.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.contains(FAB) == true) "fab" else "scrim"
    }

    private fun ComposeUiTest.rest() {
        mainClock.advanceTimeBy(MENU_SETTLE_FRAMES * FRAME_MS)
        waitForIdle()
    }

    @Test
    fun twitchyTouchesOnTheMediaMenuScrimNeverReopenALeavingMenuAndEndShownOrGoneAsTheLastFabTapWants() {
        val touches = twitchyTouches(MENU_TOUCHES)
        runBare(testTimeout = twitchyTimeout(touches * MENU_SLOW_FACTOR)) { stormMenu(touches) }
    }

    @Test
    fun aTapOutsideTheLeavingMenuAtAnyFrameOfItsCloseLeavesItClosed() = runBare {
        host()
        val corner = Offset(SCRIM_CORNER_PX, SCRIM_CORNER_PX)
        val reopened = mutableListOf<Int>()
        for (frames in 0..MENU_SETTLE_FRAMES) {
            onNodeWithContentDescription(FAB).performTouchInput { click() }
            rest()
            onRoot().performTouchInput { click(corner) }
            repeat(frames) { mainClock.advanceTimeByFrame() }
            onRoot().performTouchInput { click(corner) }
            rest()
            if (menuShown()) reopened += frames
        }
        assertEquals(emptyList(), reopened, "frames into the close after which a second tap outside the menu left it open")
    }

    private fun ComposeUiTest.stormMenu(touches: Int) {
        host()
        var wantsOpen = false
        val kinds =
            listOf(
                "fab tap",
                "scrim tap while open",
                "scrim tap while leaving",
                "scrim tap on the page",
                "twitch in the scrim corner",
                "touch on a running move",
            )
        val corner = Offset(SCRIM_CORNER_PX, SCRIM_CORNER_PX)
        fun shown() = if (menuShown()) "shown" else "gone"
        val run = chaos(MENU_SEED, touches, kinds) {
            val wasShown = menuShown()
            var dragged = false
            if (wasShown != wantsOpen) played("touch on a running move")
            val scrimRule = TapRule(
                layer = if (wasShown && wantsOpen) "scrim" else "page",
                topmost = { topmostAt(corner) },
                state = ::shown,
                frames = 1,
            ) { before -> if (before == "gone") "gone" else shown() }
            when (random.nextInt(0 until MENU_KINDS)) {
                0 -> {
                    played("fab tap")
                    val fab = fabBounds().center
                    val layer = if (wantsOpen && wasShown) "scrim" else "fab"
                    tap(onRoot(), fab, TapRule.keeps(layer, { topmostAt(fab) }, { "menu" }, frames = 1))
                    wantsOpen = !wantsOpen
                }
                1, 2 -> {
                    played(
                        if (!wasShown) {
                            "scrim tap on the page"
                        } else if (wantsOpen) {
                            "scrim tap while open"
                        } else {
                            "scrim tap while leaving"
                        },
                    )
                    tap(onRoot(), corner, scrimRule)
                    wantsOpen = false
                }
                else -> {
                    played("twitch in the scrim corner")
                    val touch = twitchTap(onRoot(), MENU_SCRIM_REACH, Rect(0f, 0f, SCRIM_CORNER_PX * 2, SCRIM_CORNER_PX * 2), scrimRule)
                    if (touch.tapped) wantsOpen = false else dragged = true
                }
            }
            pause(MENU_MAX_PAUSE_FRAMES)
            if (dragged && topmostAt(corner) != "scrim") wantsOpen = false
            note("then menu ${if (menuShown()) "shown" else "gone"}, wants ${if (wantsOpen) "open" else "gone"}")
            val settled =
                random.nextInt(MENU_SETTLE_ONE_IN) == 0 &&
                    settle({ onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot ?: Rect.Zero })
            if (settled) rest()
            if (settled) assertEquals(wantsOpen, menuShown(), "${what()}: the last tap wants the menu ${if (wantsOpen) "open" else "gone"}")
            settled
        }
        rest()
        assertEquals(wantsOpen, menuShown(), "the last tap wants the menu ${if (wantsOpen) "open" else "gone"} (seed ${run.seed})")
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
