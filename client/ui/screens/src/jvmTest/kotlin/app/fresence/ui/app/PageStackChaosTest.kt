@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.uikit.chaos
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.random.nextInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROUTE_SEED = 20261119
private const val ROUTE_INPUTS = 150
private const val ROUTE_SLOW_FACTOR = 2
private const val ROUTE_MAX_PAUSE_FRAMES = 30
private const val ROUTE_SETTLE_ONE_IN = 3
private const val ROUTE_INPUT_KINDS = 6
private const val LAST_BUTTON_TAP = 2
private const val SPOT_TAP = 3
private const val BACK_COMMIT = 4
private const val ROUTE_REST_SHARE = 10f
private const val ROUTE_WARM_MS = 1500L
private val ChaosRoutes = listOf(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About, HomeRoute.Security, HomeRoute.Devices)

@OptIn(ExperimentalTestApi::class)
class PageStackChaosTest {
    @Test
    fun tapsAndBacksAtRandomFramesOfPushesAndPopsLeaveTheStackTheLastInputsWantAndOnlyTheTopPageTakesATap() {
        val inputs = twitchyTouches(ROUTE_INPUTS)
        runComposeUiTest(testTimeout = twitchyTimeout(inputs * ROUTE_SLOW_FACTOR)) { stormRoutes(inputs) }
    }

    private fun ComposeUiTest.host(pages: PageStack<HomeRoute>): TestBack {
        mainClock.autoAdvance = false
        val back = TestBack()
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            TileTime(DemoClock().now()) {
                PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                    Column {
                        Text("page ${route.name}")
                        val others = ChaosRoutes - route
                        val shift = ChaosRoutes.indexOf(route)
                        for (other in others.drop(shift % others.size) + others.take(shift % others.size)) {
                            Box(Modifier.fillMaxWidth().height(72.dp).testTag("open_${other.name}_on_${route.name}").clickable { pages.open(other) }) {
                                Text("open ${other.name}")
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeByFrame()
        waitForIdle()
        return back
    }

    // A tap goes to the topmost composed page under it; only the top entry takes it, a leaving page or one under a push swallows it.
    private fun ComposeUiTest.stormRoutes(inputs: Int) {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val input = host(pages)
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        val tolerance = density.density / width
        fun bounds(tag: String): List<Rect> =
            onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).map { it.boundsInRoot }
        fun left(route: HomeRoute): Float? {
            val page = bounds("route_${route.name}").firstOrNull() ?: return null
            return (if (page.left > 0f) page.left else page.right - width) / width
        }
        fun shows(text: String) = onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        fun hit(point: Offset): HomeRoute? {
            val under = pages.layers.toList().lastOrNull { route -> bounds("route_${route.name}").any { it.contains(point) } }
            if (under != pages.top) return null
            return ChaosRoutes.firstOrNull { route -> bounds("open_${route.name}_on_${pages.top.name}").any { it.contains(point) } }
        }
        val model = mutableListOf<HomeRoute>(HomeRoute.Home)
        fun opened(route: HomeRoute) {
            val at = model.indexOf(route)
            if (at >= 0) {
                while (model.size > at + 1) model.removeLast()
            } else {
                model += route
            }
        }
        val spots = mutableSetOf<Offset>()
        fun keepSpots() {
            for (route in ChaosRoutes) bounds("open_${route.name}_on_${model.last().name}").forEach { spots += it.center }
        }
        keepSpots()
        val kinds = listOf("button tap", "spot tap", "swallowed tap", "back committed", "back cancelled", "pop to an entry under", "input on a moving stack")
        val run = chaos(ROUTE_SEED, inputs, kinds) {
            fun check(what: String) {
                val top = pages.layers.last()
                val place = left(top) ?: return
                // A page opened again while it leaves keeps its speed and may run off the screen before it turns; only a pass of the rest shows.
                assertTrue(place >= -tolerance, "$what: ${top.name} passed its rest at $place")
            }
            if (pages.busy) played("input on a moving stack")
            val sizeBefore = model.size
            when (val which = random.nextInt(0 until ROUTE_INPUT_KINDS)) {
                in 0..SPOT_TAP -> {
                    val buttons = ChaosRoutes.flatMap { route -> bounds("open_${route.name}_on_${pages.top.name}").map { it.center } }
                    val spot = which == SPOT_TAP || buttons.isEmpty()
                    val point = if (spot) spots.random(random) else buttons.random(random)
                    played(if (spot) "spot tap" else "button tap")
                    val target = hit(point)
                    onRoot().performTouchInput { click(point) }
                    if (target == null) played("swallowed tap") else opened(target)
                    if (model.size < sizeBefore) played("pop to an entry under")
                    note("tap at $point on ${pages.layers.toList()}, ${target?.name ?: "swallowed"}")
                }
                else -> {
                    val commit = which == BACK_COMMIT
                    played(if (commit) "back committed" else "back cancelled")
                    back(input, commit, each = { check(what()) })
                    if (commit && model.size > 1) model.removeLast()
                }
            }
            assertEquals(model, pages.entries, "${what()}: the stack after the input")
            pause(ROUTE_MAX_PAUSE_FRAMES) { check(what()) }
            val settled =
                random.nextInt(ROUTE_SETTLE_ONE_IN) == 0 && settle({ pages.layers.toList() to pages.busy }, idle = { !pages.busy }, each = { check(what()) })
            if (settled) {
                val top = model.last()
                assertEquals(model, pages.layers.toList(), "${what()}: a page stayed composed at rest")
                assertEquals(0f, left(top) ?: Float.NaN, tolerance / ROUTE_REST_SHARE, "${what()}: ${top.name} rests off its place")
                assertTrue(shows("page ${top.name}"), "${what()}: the top page is not on the screen")
                model.dropLast(1).forEach { assertTrue(!shows("page ${it.name}"), "${what()}: ${it.name} shows under the top page") }
                keepSpots()
            }
            settled
        }
        mainClock.advanceTimeBy(ROUTE_WARM_MS)
        waitForIdle()
        assertEquals(model, pages.layers.toList(), "the stack the last inputs want (seed ${run.seed})")
    }
}
