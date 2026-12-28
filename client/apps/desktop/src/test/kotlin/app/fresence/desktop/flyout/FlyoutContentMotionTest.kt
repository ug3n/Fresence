package app.fresence.desktop.flyout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.next
import app.fresence.ui.feedback.LogReports
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runDesktopComposeUiTest
import kotlinx.coroutines.MainScope
import kotlinx.datetime.TimeZone
import okhttp3.OkHttpClient
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val SETTLED_FRAMES = 60
private const val JUMP_SHARE = 0.6f
private const val EDGE_DP = 1.5f
private const val ESTIMATE_DP = 10f
private const val ACTIONS_TEXT = "Go hidden"
private const val LAST_TILE_TEXT = "Photos and clips"

@OptIn(ExperimentalTestApi::class)
class FlyoutContentMotionTest {
    private val clock = DemoClock()
    private val now = clock.now()
    private val agent = SampleAgent(clock)
    private val panels = FlyoutActionsState(LogReports { now }, MainScope(), OkHttpClient(), {}) {}
    private val flyout = FlyoutState(agent, clock, TimeZone.UTC)
    private val full = flyoutView(agent.model.value, now)
    private val ready = full.copy(people = full.people.take(3))

    private var view by mutableStateOf(ready)
    private var cardHeight by mutableFloatStateOf(0f)
    private var windowHeight = 0f

    private val windowHeights = mutableListOf<Float>()
    private val cardHeights = mutableListOf<Float>()
    private val tileGaps = mutableListOf<Float>()

    private fun ComposeUiTest.open(initial: FlyoutView) {
        view = initial
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(
                LocalNow provides mutableStateOf(now),
                LocalZone provides TimeZone.UTC,
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
            ) {
                MaterialTheme {
                    val target = flyoutHeight(view.people.size, withActions = view.mode == FlyoutMode.Ready)
                    windowHeight = rememberWindowHeight(target, open = true) { cardHeight.dp }.value
                    Box(Modifier.width(320.dp)) {
                        FlyoutSurface(onHeight = { cardHeight = it.value }) {
                            FlyoutContent(view, panels, flyout, DesktopPlatform(), onOpen = {}, onPicking = {}, onOpenVideo = {})
                        }
                    }
                }
            }
        }
        frames(SETTLED_FRAMES)
    }

    private fun ComposeUiTest.frames(count: Int, record: Boolean = false) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        if (record) {
            windowHeights += windowHeight
            cardHeights += cardHeight
            tileBottom()?.let { tileGaps += cardHeight - it }
        }
    }

    private fun ComposeUiTest.tileBottom() = onAllNodesWithText(LAST_TILE_TEXT).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.bottom

    private fun assertActionsKeepTheirBottom(name: String) {
        assertTrue(tileGaps.size > SETTLED_FRAMES / 2, "$name: the action tiles were not measured: $tileGaps")
        val rest = tileGaps.last()
        tileGaps.forEachIndexed { frame, gap ->
            assertTrue(abs(gap - rest) <= EDGE_DP, "$name: frame $frame cuts the action tiles, $gap below them instead of $rest")
        }
    }

    private fun ComposeUiTest.change(next: FlyoutView) {
        val startCard = cardHeight
        val startWindow = windowHeight
        view = next
        frames(SETTLED_FRAMES, record = true)
        cardHeights.add(0, startCard)
        windowHeights.add(0, startWindow)
    }

    private fun assertGlides(name: String) {
        val moved = abs(cardHeights.last() - cardHeights.first())
        val biggest = cardHeights.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(moved > 8f, "$name: the card did not change height: $cardHeights")
        assertTrue(biggest < moved * JUMP_SHARE, "$name: the card jumped $biggest of $moved in one frame: $cardHeights")
    }

    private fun assertWindowNeverClipsCard(name: String) {
        cardHeights.zip(windowHeights).forEachIndexed { frame, (card, window) ->
            assertTrue(window >= card - EDGE_DP, "$name: frame $frame clips the card, window $window card $card")
        }
    }

    @Test
    fun aFriendComingOnlineGrowsTheCardAndTheWindowInsteadOfJumping() = runDesktopComposeUiTest {
        open(ready.copy(people = ready.people.dropLast(1)))
        change(ready)

        assertGlides("friend joins")
        assertWindowNeverClipsCard("friend joins")
        assertActionsKeepTheirBottom("friend joins")
        assertEquals(windowHeights.last(), cardHeights.last(), ESTIMATE_DP)
        assertTrue(windowHeights.take(4).max() >= cardHeights.last() - EDGE_DP, "the window lacks room for the joining row: ${windowHeights.take(4)}")
    }

    @Test
    fun aFriendLeavingFoldsTheCardBeforeTheWindowShrinks() = runDesktopComposeUiTest {
        open(ready)
        change(ready.copy(people = ready.people.dropLast(1)))

        assertGlides("friend leaves")
        assertWindowNeverClipsCard("friend leaves")
        assertActionsKeepTheirBottom("friend leaves")
        assertEquals(windowHeights.first(), windowHeights[2], EDGE_DP)
        assertEquals(windowHeights.last(), cardHeights.last(), ESTIMATE_DP)
    }

    @Test
    fun connectingBecomingReadyFadesTheLineAndGrowsTheCardGradually() = runDesktopComposeUiTest {
        open(ready.copy(mode = FlyoutMode.Connecting, people = emptyList()))
        change(ready)

        assertGlides("connecting to ready")
        assertWindowNeverClipsCard("connecting to ready")
        assertEquals(windowHeights.last(), cardHeights.last(), ESTIMATE_DP)
    }

    @Test
    fun signingInFadesTheActionsInInsteadOfCuttingThemIn() = runDesktopComposeUiTest {
        open(ready.copy(mode = FlyoutMode.SignedOut, people = emptyList()))
        assertTrue(onAllNodesWithText(ACTIONS_TEXT).fetchSemanticsNodes().isEmpty(), "actions shown while signed out")
        change(ready.copy(people = emptyList()))

        assertGlides("signed in")
        assertWindowNeverClipsCard("signed in")
        assertTrue(onAllNodesWithText(ACTIONS_TEXT).fetchSemanticsNodes().isNotEmpty(), "no actions after signing in")
    }

    @Test
    fun signingOutFadesTheActionsOutBeforeTheCardFolds() = runDesktopComposeUiTest {
        open(ready.copy(people = emptyList()))
        change(ready.copy(mode = FlyoutMode.SignedOut, people = emptyList()))

        assertGlides("signed out")
        assertWindowNeverClipsCard("signed out")
        assertTrue(cardHeights[2] > cardHeights.first() - 4f, "the card folded before the actions faded out: ${cardHeights.take(6)}")
    }
}
