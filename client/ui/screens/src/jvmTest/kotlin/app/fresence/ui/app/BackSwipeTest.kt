package app.fresence.ui.app

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavBackStack
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DemoClock
import app.fresence.uikit.now
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

// Recorded gestures from both phones replayed into the stack host frame by frame. A page jumps when one frame moves it by
// more than JUMP_FLOOR of the width and more than JUMP_OVER_NEIGHBOURS times the larger of its two neighbour frames, the
// rule `tools/test/sheet motion` applies to a video.
@OptIn(ExperimentalTestApi::class)
class BackSwipeTest {
    @Test
    fun aCommittedSwipeLeavesFromWhereThePageWasAndHomeEndsInPlace() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var homeTiles: State<Boolean>? = null
        val back = host(pages) { route ->
            Text("page ${route.name}")
            if (route == HomeRoute.Home) homeTiles = LocalTilesShown.current
        }
        var previewed = false
        val frames = play(back, BackFixture.load("$phone/handler-commit"), pages) {
            val settings = it[HomeRoute.Settings]
            if (settings != null && settings > PREVIEWED && HomeRoute.Settings in pages.entries) {
                previewed = true
                assertFalse(homeTiles!!.value, "$phone: Home tiles run under the preview")
                assertFalse(showsText("page Home"), "$phone: Home is in semantics under the preview")
            }
        }
        assertTrue(previewed, "$phone: Settings never moved with the gesture")
        assertNoJump(frames, phone)
        assertEquals(listOf(HomeRoute.Home), pages.entries, phone)
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList(), phone)
        assertEquals(0f, frames.last().getValue(HomeRoute.Home), phone)
    }

    @Test
    fun homeResumesItsTilesInTheFrameAfterTheSwipedPageIsGone() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var homeTiles = false
        var homeRuns = 0
        val back = host(pages) { route ->
            if (route == HomeRoute.Home) {
                TilesReader {
                    homeRuns++
                    homeTiles = it
                }
            }
        }
        var runs = homeRuns
        val ran = mutableListOf<Boolean>()
        val frames = play(back, BackFixture.load("$phone/handler-commit"), pages) {
            ran += homeRuns > runs
            runs = homeRuns
        }
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList(), phone)
        assertTrue(homeTiles, "$phone: Home tiles are held at rest")
        val gone = frames.indexOfFirst { HomeRoute.Settings !in it }
        val composed = ran.indices.filter { ran[it] }
        assertEquals(listOf(gone + 1), composed, "$phone: Settings is gone in frame $gone, Home composes in frames $composed")
    }

    @Test
    fun aCancelledSwipeReturnsThePageWithItsState() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var taps: MutableIntState? = null
        val back = host(pages) { route -> if (route == HomeRoute.Settings) taps = rememberSaveable { mutableIntStateOf(0) } }
        runOnIdle { taps!!.intValue = 3 }
        val frames = play(back, BackFixture.load("$phone/handler-cancel-late"), pages)
        assertNoJump(frames, phone)
        assertTrue(frames.maxOf { it[HomeRoute.Settings] ?: 0f } > PREVIEWED, "$phone: Settings never moved with the gesture")
        assertRestsOn(HomeRoute.Settings, pages, frames, phone)
        assertEquals(3, taps!!.intValue, phone)
    }

    @Test
    fun aFlingLeavesWithoutReturningTowardRest() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val fixture = BackFixture.load("$phone/handler-fling")
        var sampled = 0
        var released = -1
        val frames = play(back, fixture, pages) {
            if (released < 0 && pages.entries.size == 1) released = sampled
            sampled++
        }
        assertNoJump(frames, phone)
        assertEquals(listOf(HomeRoute.Home), pages.entries, phone)
        val leave = frames.drop(released).mapNotNull { it[HomeRoute.Settings] }
        leave.zipWithNext().forEach { (a, b) -> assertTrue(b >= a, "$phone: Settings went back from $a to $b after the release") }
    }

    @Test
    fun fiveCancelsStartedDuringTheReturnMoveThePagesContinuously() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val frames = play(back, BackFixture.load("$phone/handler-cancel-5"), pages)
        assertNoJump(frames, phone)
        assertRestsOn(HomeRoute.Settings, pages, frames, phone)
    }

    @Test
    fun aTouchWhereTheReturningPageMovedAwayDoesNotReachThePageUnder() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        var homeDowns = 0
        val back = host(pages) { route ->
            if (route == HomeRoute.Home) {
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            homeDowns++
                        }
                    },
                )
            }
        }
        var touches = 0
        play(back, BackFixture.load("$phone/handler-cancel-5"), pages) {
            if ((it[HomeRoute.Settings] ?: 0f) > PREVIEWED) {
                touches++
                onRoot().performTouchInput {
                    down(Offset(1f, centerY))
                    up()
                }
            }
        }
        assertTrue(touches > 0, "$phone: Settings never moved away from the left edge")
        assertEquals(0, homeDowns, "$phone: $homeDowns of $touches touches at the left edge reached Home under Settings")
    }

    @Test
    fun aSwipeDuringAPushFollowsTheGestureFromWhereThePageWas() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        mainClock.autoAdvance = false
        val frames = mutableListOf<Map<HomeRoute, Float>>()
        pages.open(HomeRoute.About)
        repeat(PUSH_FRAMES) {
            mainClock.advanceTimeByFrame()
            frames += sample(pages)
        }
        assertTrue(frames.last().getValue(HomeRoute.About) > PREVIEWED, "$phone: About already rests")
        frames += play(back, BackFixture.load("$phone/handler-commit"), pages)
        assertNoJump(frames, phone)
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Settings), pages.entries, phone)
    }

    @Test
    fun aSecondSwipeDuringALeaveMovesTheNextPage() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings, HomeRoute.About, HomeRoute.Security))
        val back = host(pages) {}
        val frames = play(back, BackFixture.load("$phone/handler-fling"), pages, settle = 0).toMutableList()
        assertTrue(HomeRoute.Security in pages.layers, "$phone: Security left before the second swipe")
        val second = play(back, BackFixture.load("$phone/handler-commit"), pages)
        assertTrue(second.any { (it[HomeRoute.About] ?: 0f) > PREVIEWED && it.containsKey(HomeRoute.Settings) }, "$phone: the second swipe did not move About")
        frames += second
        assertNoJump(frames, phone)
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Settings), pages.entries, phone)
    }

    @Test
    fun aSwipeFromTheRightEdgeClosesThePage() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val frames = play(back, BackFixture.load("$phone/handler-right-edge"), pages)
        assertNoJump(frames, phone)
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList(), phone)
    }

    @Test
    fun aCompletedWithNoProgressPlaysThePop() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val frames = play(back, BackFixture.load("$phone/handler-button"), pages)
        assertNoJump(frames, phone)
        assertTrue(frames.count { it.containsKey(HomeRoute.Settings) } > PUSH_FRAMES, "$phone: Settings vanished instead of leaving")
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList(), phone)
    }

    @Test
    fun aCancelArrivingAwayFromRestReturnsWithoutAJump() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val recorded = BackFixture.load("$phone/handler-cancel-late").events
        val peak = recorded.indices.maxBy { recorded[it].progress }
        val fixture = BackFixture(recorded.take(peak + 1) + recorded.last())
        val frames = play(back, fixture, pages)
        assertNoJump(frames, phone)
        assertRestsOn(HomeRoute.Settings, pages, frames, phone)
    }

    @Test
    fun aRoomOpenedDuringASwipeIsWhereTheReleaseLands() = eachPhone { phone ->
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val recorded = BackFixture.load("$phone/handler-commit").events
        val frames = play(back, BackFixture(recorded.take(recorded.size / 2)), pages, settle = 0).toMutableList()
        pages.reset(HomePath)
        frames += play(back, BackFixture(recorded.drop(recorded.size / 2)), pages)
        assertNoJump(frames, phone)
        assertEquals(HomePath, pages.entries, phone)
        assertEquals(HomePath, pages.layers.toList(), phone)
        assertFalse(back.taken, "$phone: the host takes back on Home at rest")
    }

    @Test
    fun aFlingIntoAPopLeavesWithoutPushingThePageUnderPastItsPlace() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val fling = fling(widthDp(), listOf(0f to 1f - FLING_END), BackFixture.Phase.COMPLETED)
        val frames = play(back, fling, pages)
        assertEquals(listOf(HomeRoute.Home), pages.layers.toList())
        val passed = frames.maxOf { it.getValue(HomeRoute.Home) }
        assertTrue(passed <= PASS_LIMIT_DP / widthDp(), "Home passed its place by ${passed * widthDp()} dp")
    }

    @Test
    fun aFlingIntoAReturnStopsThePageAtItsPlace() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        val fling = fling(widthDp(), listOf(0f to FLING_TURN, FLING_TURN to FLING_END), BackFixture.Phase.CANCELLED)
        val frames = play(back, fling, pages)
        assertRestsOn(HomeRoute.Settings, pages, frames, "fling")
        val passed = -frames.minOf { it.getValue(HomeRoute.Settings) }
        assertTrue(passed <= PASS_LIMIT_DP / widthDp(), "Settings passed its place by ${passed * widthDp()} dp")
    }

    @Test
    fun aFingerThatGoesBackToTheEdgeAfterTheFirstFrameNeverPullsThePageLeftOfItsPlace() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        mainClock.autoAdvance = false
        back.dispatch(event(BackFixture.Phase.STARTED, 0f))
        back.dispatch(event(BackFixture.Phase.PROGRESSED, 0.1f))
        val frames = mutableListOf(sample(pages))
        repeat(2) {
            mainClock.advanceTimeByFrame()
            frames += sample(pages)
        }
        back.dispatch(event(BackFixture.Phase.PROGRESSED, 0f))
        repeat(PUSH_FRAMES) {
            mainClock.advanceTimeByFrame()
            frames += sample(pages)
        }
        val passed = -frames.minOf { it.getValue(HomeRoute.Settings) }
        assertTrue(passed <= PASS_LIMIT_DP / widthDp(), "Settings went ${passed * widthDp()} dp left of its place with the finger on the edge")
        back.dispatch(event(BackFixture.Phase.CANCELLED, 0f))
        frames += play(back, BackFixture(emptyList()), pages)
        assertRestsOn(HomeRoute.Settings, pages, frames, "jerk")
    }

    @Test
    fun aCommitReleasedWhileThePageFollowsAFingerGoingBackNeverSwingsLeftOfItsPlace() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val back = host(pages) {}
        mainClock.autoAdvance = false
        val frames = mutableListOf<Map<HomeRoute, Float>>()
        fun step(count: Int) = repeat(count) {
            mainClock.advanceTimeByFrame()
            frames += sample(pages)
        }
        fun progress(vararg values: Float) = values.forEach { back.dispatch(event(BackFixture.Phase.PROGRESSED, it)) }
        back.dispatch(event(BackFixture.Phase.STARTED, 0f))
        progress(0.13f, 0.29f)
        step(1)
        progress(0.37f)
        step(3)
        progress(0.22f, 0.11f, 0.02f)
        step(2)
        back.back()
        repeat(PUSH_FRAMES) {
            mainClock.advanceTimeByFrame()
            frames += sample(pages)
        }
        val passed = -frames.mapNotNull { it[HomeRoute.Settings] }.min()
        assertTrue(passed <= PASS_LIMIT_DP / widthDp(), "Settings went ${passed * widthDp()} dp left of its place before it left")
        assertEquals(listOf(HomeRoute.Home), pages.entries)
    }

    @Test
    fun twitchyBackGesturesLeaveTheTopPageAtRestOrPoppedOnceAndNeverPassIt() {
        val gestures = twitchyTouches(TWITCHY_GESTURES)
        runComposeUiTest(testTimeout = twitchyTimeout(gestures)) { twitchyBack(gestures) }
    }

    private class Watch(val route: HomeRoute, val sign: Int, var last: Float)

    // Rest states: the top page shown at 0 with the pages under it out of semantics, the stack equal to the model; a
    // commit pops the top page once and a cancel keeps it. Starts land on a running push, return or pop; a commit
    // released while the page still catches up with a finger that went back leaves without swinging past its place.
    private fun ComposeUiTest.twitchyBack(gestures: Int) {
        val seed = twitchySeed(TWITCHY_SEED)
        val random = Random(seed)
        val model = (listOf(HomeRoute.Home) + SPARE_ROUTES.shuffled(random).take(1 + random.nextInt(SPARE_ROUTES.size))).toMutableList()
        val pages = PageStack(NavBackStack<HomeRoute>(*model.toTypedArray()))
        val back = host(pages) { route -> Text("page ${route.name}") }
        mainClock.autoAdvance = false
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        val tolerance = density.density / width
        fun left(route: HomeRoute): Float? {
            val bounds = onAllNodesWithTag("route_${route.name}", useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()?.boundsInRoot ?: return null
            return (if (bounds.left > 0f) bounds.left else bounds.right - width) / width
        }
        val log = mutableListOf<String>()
        val events = mutableListOf<String>()
        fun where() = "seed $seed after ${log.takeLast(LOG_TAIL)}, events ${events.takeLast(EVENT_TAIL)}, stack $model"
        var watch: Watch? = null
        val trail = ArrayDeque<Pair<HomeRoute, Float>>()
        fun frame() {
            mainClock.advanceTimeByFrame()
            val top = pages.layers.last()
            val place = left(top)
            if (place != null) trail.addLast(top to place)
            if (trail.size > VELOCITY_FRAMES) trail.removeFirst()
            val floor = -tolerance
            if (place != null && place !in floor..1f + tolerance) fail("${top.name} passed rest or its edge at $place: ${where()}")
            watch?.let {
                val now = left(it.route)
                if (now == null) {
                    watch = null
                } else {
                    if (it.sign * (now - it.last) < -tolerance) fail("${it.route.name} went back from ${it.last} to $now after its release: ${where()}")
                    it.last = now
                }
            }
        }
        fun step(frames: Int) {
            if (frames > 0) events += "$frames frames"
            repeat(frames) { frame() }
        }
        fun send(phase: BackFixture.Phase, progress: Float) {
            events += "$phase $progress"
            back.dispatch(event(phase, progress))
        }
        fun watch(route: HomeRoute, sign: Int) {
            val steady = trail.size == VELOCITY_FRAMES && trail.all { (page, _) -> page == route } &&
                trail.zipWithNext().all { (a, b) -> sign * (b.second - a.second) >= 0f }
            if (steady) watch = left(route)?.let { Watch(route, sign, it) }
        }
        var rests = 0
        fun rested() {
            assertEquals(model, pages.entries, "the stack is the model: ${where()}")
            if (pages.busy) return
            rests++
            assertEquals(model, pages.layers.toList(), "a page stayed composed at rest: ${where()}")
            assertEquals(0f, left(model.last())!!, tolerance / REST_SHARE_OF_TOLERANCE, "${model.last().name} rests off its place: ${where()}")
            assertTrue(showsText("page ${model.last().name}"), "the top page is not on the screen: ${where()}")
            model.dropLast(1).forEach { assertFalse(showsText("page ${it.name}"), "${it.name} shows under the top page: ${where()}") }
        }
        var commits = 0
        var cancels = 0
        var caught = 0
        var pushes = 0
        repeat(gestures) { gesture ->
            if (model.size == 1 || (model.size < SPARE_ROUTES.size + 1 && random.nextInt(PUSH_ONE_IN) == 0)) {
                val page = SPARE_ROUTES.filter { it !in model }.random(random)
                log += "$gesture push ${page.name}"
                watch = null
                pages.open(page)
                model += page
                pushes++
                step(1 + random.nextInt(MAX_WAIT_FRAMES))
                rested()
            }
            if (pages.busy) caught++
            watch = null
            val button = random.nextInt(BUTTON_ONE_IN) == 0
            val commit = button || random.nextInt(COMMIT_ONE_IN) == 0
            var progress = 0f
            if (!button) {
                send(BackFixture.Phase.STARTED, 0f)
                repeat(1 + random.nextInt(MAX_PROGRESS_STEPS)) {
                    val frames = random.nextInt(MAX_STEP_FRAMES + 1)
                    step(frames)
                    val reach = MAX_FINGER_PER_FRAME * frames.coerceAtLeast(1)
                    progress = (progress + reach * (random.nextFloat() * 2f - 0.8f)).coerceIn(0f, 1f)
                    send(BackFixture.Phase.PROGRESSED, progress)
                }
                step(random.nextInt(MAX_STEP_FRAMES + 1))
            }
            log += "$gesture ${if (button) {
                "button"
            } else if (commit) {
                "commit"
            } else {
                "cancel"
            }} at $progress"
            if (commit) {
                commits++
                events += "back"
                back.back()
                val popped = model.removeLast()
                watch(popped, 1)
            } else {
                cancels++
                while (progress > 0f) {
                    progress = if (progress < 0.005f) 0f else progress * SYSTEM_RETURN_PER_FRAME
                    send(BackFixture.Phase.PROGRESSED, progress)
                    step(1)
                }
                send(BackFixture.Phase.CANCELLED, 0f)
                watch(model.last(), -1)
            }
            step(if (random.nextInt(SETTLE_ONE_IN) == 0) SETTLE_FRAMES else random.nextInt(MAX_WAIT_FRAMES))
            rested()
        }
        step(SETTLE_FRAMES)
        rested()
        assertFalse(pages.busy, "the stack still moves after ${SETTLE_FRAMES} frames: ${where()}")
        assertTrue(rests > gestures / 4, "$rests rest checks")
        assertTrue(caught > gestures / 4, "$caught gestures started on a running move")
        assertTrue(commits > 0 && cancels > 0 && pushes > 0, "commits $commits cancels $cancels pushes $pushes")
    }

    private fun event(phase: BackFixture.Phase, progress: Float) = BackFixture.Event(phase, progress, NavigationEvent.EDGE_LEFT, 0f, 0L)

    private fun ComposeUiTest.widthDp(): Float = with(density) { onRoot().fetchSemanticsNode().boundsInRoot.width.toDp().value }

    private fun fling(widthDp: Float, runs: List<Pair<Float, Float>>, end: BackFixture.Phase): BackFixture {
        val perFrame = FLING_DP_PER_SEC / widthDp * PHONE_FRAME_MS / 1000f
        val events = mutableListOf(BackFixture.Event(BackFixture.Phase.STARTED, runs.first().first, NavigationEvent.EDGE_LEFT, 0f, 0L))
        var frame = 0
        for ((from, to) in runs) {
            val steps = (abs(to - from) / perFrame).roundToInt().coerceAtLeast(1)
            for (step in 1..steps) {
                frame++
                val progress = from + (to - from) * step / steps
                val atMillis = (frame * PHONE_FRAME_MS).roundToInt().toLong()
                events += BackFixture.Event(BackFixture.Phase.PROGRESSED, progress, NavigationEvent.EDGE_LEFT, 0f, atMillis)
            }
        }
        events += BackFixture.Event(end, 0f, NavigationEvent.EDGE_LEFT, 0f, ((frame + 1) * PHONE_FRAME_MS).roundToInt().toLong())
        return BackFixture(events)
    }

    private fun eachPhone(case: ComposeUiTest.(String) -> Unit) {
        for (phone in PHONES) runComposeUiTest { case(phone) }
    }

    private fun ComposeUiTest.host(pages: PageStack<HomeRoute>, page: @Composable (HomeRoute) -> Unit): TestBack {
        val back = TestBack()
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            TileTime(DemoClock().now()) { PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD), page = page) }
        }
        waitForIdle()
        return back
    }

    // The phones send the gesture once per display frame, so the events of one recorded frame go into one test frame and a
    // pause in the recording becomes as many empty frames; the 16 ms test frame would otherwise beat against the 16.7 ms one.
    private fun ComposeUiTest.play(
        back: TestBack,
        fixture: BackFixture,
        pages: PageStack<HomeRoute>,
        settle: Int = SETTLE_FRAMES,
        onFrame: (Map<HomeRoute, Float>) -> Unit = {},
    ): List<Map<HomeRoute, Float>> {
        mainClock.autoAdvance = false
        val frames = mutableListOf<Map<HomeRoute, Float>>()
        fun frame() {
            mainClock.advanceTimeByFrame()
            frames += sample(pages).also(onFrame)
        }
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        for (event in fixture.events) {
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < PHONE_FRAME_MS / 2) group += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, group ->
            group.forEach(back::dispatch)
            frame()
            val next = groups.getOrNull(at + 1) ?: return@forEachIndexed
            repeat(((next.first().atMillis - group.first().atMillis) / PHONE_FRAME_MS).roundToInt() - 1) { frame() }
        }
        repeat(settle) { frame() }
        return frames
    }

    // Left edge of every composed page as a share of the width; semantics bounds are clipped to the window, so a page
    // past the left edge is measured by its right edge.
    private fun ComposeUiTest.sample(pages: PageStack<HomeRoute>): Map<HomeRoute, Float> {
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        return pages.layers.toList().mapNotNull { route ->
            val node = onAllNodesWithTag("route_${route.name}", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() ?: return@mapNotNull null
            val bounds = node.boundsInRoot
            route to (if (bounds.left > 0f) bounds.left else bounds.right - width) / width
        }.toMap()
    }

    private fun assertRestsOn(route: HomeRoute, pages: PageStack<HomeRoute>, frames: List<Map<HomeRoute, Float>>, phone: String) {
        assertEquals(listOf(HomeRoute.Home, route), pages.entries, phone)
        assertEquals(listOf(HomeRoute.Home, route), pages.layers.toList(), phone)
        assertEquals(0f, frames.last().getValue(route), phone)
    }

    private fun assertNoJump(frames: List<Map<HomeRoute, Float>>, phone: String) {
        for (route in frames.flatMap { it.keys }.toSet()) {
            val steps = frames.map { it[route] }.zipWithNext { a, b -> if (a != null && b != null) abs(b - a) else null }
            steps.forEachIndexed { at, step ->
                if (step == null || step <= JUMP_FLOOR) return@forEachIndexed
                val neighbours = max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
                if (step > JUMP_OVER_NEIGHBOURS * neighbours) {
                    fail("$phone: ${route.name} jumps by $step of the width in frame ${at + 1} (neighbours $neighbours): ${frames.map { it[route] }}")
                }
            }
        }
    }

    private companion object {
        val PHONES = listOf("PJZ110", "23021RAAEG")
        const val SETTLE_FRAMES = 40
        const val PHONE_FRAME_MS = 1000f / 60
        const val PUSH_FRAMES = 4
        const val PREVIEWED = 0.05f
        const val JUMP_FLOOR = 0.03f
        const val JUMP_OVER_NEIGHBOURS = 2f
        const val FLING_DP_PER_SEC = 4000f
        const val FLING_TURN = 0.7f
        const val FLING_END = 0.04f
        const val PASS_LIMIT_DP = 0.5f
        const val TWITCHY_SEED = 1118
        const val TWITCHY_GESTURES = 150
        const val PUSH_ONE_IN = 4
        const val BUTTON_ONE_IN = 10
        const val COMMIT_ONE_IN = 4
        const val SETTLE_ONE_IN = 5
        const val MAX_PROGRESS_STEPS = 8
        const val MAX_STEP_FRAMES = 3
        const val MAX_FINGER_PER_FRAME = 0.15f
        const val SYSTEM_RETURN_PER_FRAME = 0.62f
        const val MAX_WAIT_FRAMES = 20
        const val REST_SHARE_OF_TOLERANCE = 10f
        const val LOG_TAIL = 5
        const val EVENT_TAIL = 40
        const val VELOCITY_FRAMES = 6
        val SPARE_ROUTES = listOf(HomeRoute.Settings, HomeRoute.About, HomeRoute.Security)
    }
}
