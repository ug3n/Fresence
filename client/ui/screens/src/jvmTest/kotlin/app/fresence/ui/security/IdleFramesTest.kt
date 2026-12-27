package app.fresence.ui.security

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.tile.LinearMeter
import app.fresence.demo.DemoClock
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.HomeRoute
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.PageStack
import app.fresence.ui.app.TileTime
import app.fresence.ui.season.SeasonSnow
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.framesRequested
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val PUSH_SETTLE_MS = 800L
private const val IDLE_WINDOW_MS = 5_000L
private const val METER_APART_MS = 407L
private val LongestCycle = 13.seconds
private val Card = SecurityCard("abcdef0123456789", "Anna", "Pixel", null, null, emptyList(), true, null)

@OptIn(ExperimentalTestApi::class)
class IdleFramesTest {
    private fun ComposeUiTest.show(limit: Duration? = DefaultAnimationLimit, content: @Composable () -> Unit) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAnimationLimit provides limit) {
                TileTime(DemoClock().now()) { MaterialTheme { Box(Modifier.fillMaxSize()) { content() } } }
            }
        }
    }

    private fun runBare(block: ComposeUiTest.() -> Unit) = runComposeUiTest { block() }

    private fun ComposeUiTest.afterTheScenesRan() = mainClock.advanceTimeBy((DefaultAnimationLimit + LongestCycle).inWholeMilliseconds)

    @Test
    fun anIdleSecurityPageRequestsNoFrameOnceItsSceneHasRun() = runBare {
        show { SecurityContent(Card, {}, {}, {}) }
        assertTrue(framesRequested(IDLE_WINDOW_MS) > 0, "the hero scene does not play")
        afterTheScenesRan()
        assertEquals(0, framesRequested(IDLE_WINDOW_MS))
    }

    @Test
    fun theSecurityHeroStopsAtTheCycleEndingPastTheLimit() = runBare {
        show { SecurityContent(Card, {}, {}, {}) }
        mainClock.advanceTimeBy(15_000L)
        assertTrue(framesRequested(400L) > 0, "the hero scene stops before its second cycle ends")
        mainClock.advanceTimeBy(800L)
        assertEquals(0, framesRequested(IDLE_WINDOW_MS))
    }

    @Test
    fun anIdleSecurityPageKeepsMovingWhenTheLimitIsAlways() = runBare {
        show(limit = null) { SecurityContent(Card, {}, {}, {}) }
        afterTheScenesRan()
        assertTrue(framesRequested(IDLE_WINDOW_MS) > 0)
    }

    @Test
    fun theScreenRestsBetweenTheSharedFramesOfTheSnowAndThePlayingMeters() = runBare {
        var meters by mutableIntStateOf(1)
        var eachFrame by mutableStateOf(false)
        show(limit = null) {
            SeasonSnow()
            LaunchedEffect(eachFrame) { while (eachFrame) awaitDrawn() }
            Column { repeat(meters) { LinearMeter({ 0.5f }, wavy = true, Modifier.width(100.dp)) } }
        }
        mainClock.advanceTimeBy(METER_APART_MS)
        meters = 3
        mainClock.advanceTimeBy(PUSH_SETTLE_MS)
        val busy = framesRequested(IDLE_WINDOW_MS)
        eachFrame = true
        mainClock.advanceTimeBy(PUSH_SETTLE_MS)
        val always = framesRequested(IDLE_WINDOW_MS)
        assertTrue(busy in 1..always / 4, "a frame is due in $busy of $always probes")
    }

    @Test
    fun securityCoveredByAStillPageRequestsNoFrame() = runBare {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Security))
        show {
            PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                if (route == HomeRoute.Security) SecurityContent(Card, {}, {}, {})
            }
        }
        mainClock.advanceTimeBy(PUSH_SETTLE_MS)
        assertTrue(framesRequested(IDLE_WINDOW_MS / 5) > 0, "the uncovered page does not play")
        pages.open(HomeRoute.Licenses)
        mainClock.advanceTimeBy(PUSH_SETTLE_MS)
        assertEquals(0, framesRequested(IDLE_WINDOW_MS))
    }
}
