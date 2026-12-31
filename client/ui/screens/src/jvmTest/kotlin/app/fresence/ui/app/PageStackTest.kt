package app.fresence.ui.app

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DemoClock
import app.fresence.ui.PageLoading
import app.fresence.ui.SettingsColumn
import app.fresence.ui.settings.LeaveEffect
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.MotionLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.position
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PageStackTest {
    @Test
    fun aPlainPushMountsAnEmptyPageMovesItNextAndComposesItsBodyFromTheSecondMovingFrame() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var composed = false
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                    if (route == HomeRoute.Settings) {
                        SideEffect { composed = true }
                        Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                }
            }
        }
        waitForIdle()
        val width = onRoot().fetchSemanticsNode().boundsInRoot.width
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        val frames = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val left = onAllNodesWithTag("route_Settings", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x
            val red = if (left == null || left >= width - 1f) 0f else 1f - onRoot().captureToImage().toPixelMap().let { it[it.width - 1, it.height / 2].green }
            Triple(left, composed, red)
        }
        val mount = frames.indexOfFirst { it.first != null }
        assertTrue(mount in 0 until FRAMES - 2, "the page is never mounted: $frames")
        assertEquals(width, checkNotNull(frames[mount].first), 1f, "the page is not drawn where it starts in its mount frame: $frames")
        assertFalse(frames[mount].second, "the mount frame composes the page body: $frames")
        assertTrue(checkNotNull(frames[mount + 1].first) < width - 1f, "the page holds its start in the frame after its mount: $frames")
        assertFalse(frames[mount + 1].second, "the first moving frame composes the page body: $frames")
        assertTrue(frames[mount + 2].second, "the second moving frame does not compose the page body: $frames")
        val shown = frames.drop(mount + 2).map { it.third }.dropWhile { it < SEEN }
        assertTrue(shown.isNotEmpty() && shown.first() < HALF, "the body pops in at full alpha: ${frames.map { it.third }}")
        assertEquals(1f, shown.last(), STEP, "the body is not fully in at rest: $shown")
    }

    @Test
    fun thePageUnderAPushStopsItsTilesInAFrameWhereNothingMoves() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var homeRuns = 0
        var homeTiles = true
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                    if (route == HomeRoute.Home) {
                        TilesReader {
                            homeRuns++
                            homeTiles = it
                        }
                    }
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        var runs = homeRuns
        var last: Float? = null
        val frames = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val left = onAllNodesWithTag("route_Settings", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x
            val ran = homeRuns > runs
            runs = homeRuns
            Triple(left, ran, left != last).also { last = left }
        }
        assertEquals(0f, frames.last().first, "the push did not rest: $frames")
        assertFalse(homeTiles, "Home tiles still run under the page at rest")
        frames.forEachIndexed { at, (left, ran, moved) ->
            assertFalse(ran && moved, "Home composes in frame $at, which moves Settings to $left: ${frames.map { it.first }}")
        }
    }

    @Test
    fun tilesOfAPageReadItsMoveAsAPauseUntilItRests() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var paused: () -> Boolean = { false }
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                    if (route == HomeRoute.Settings) paused = LocalLivePaused.current
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        val frames = List(SETTLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            pages.moving to paused()
        }
        assertTrue(frames.any { (moving, read) -> moving && read }, "the tiles of the moving page never read a pause: $frames")
        assertFalse(frames.any { (moving, read) -> !moving && read }, "the tiles read a pause while nothing moves: $frames")
    }

    private fun ComposeUiTest.homeAndKeptSettings(onMade: () -> Unit, onHomeClick: () -> Unit = {}): PageStack<HomeRoute> {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(
                    pages,
                    Motion.route(PAGE_POSITION_THRESHOLD),
                    { route ->
                        NavEntry(route) {
                            if (route == HomeRoute.Home) {
                                Box(Modifier.fillMaxSize().clickable(onClick = onHomeClick).testTag("home"))
                            } else {
                                remember { onMade() }
                                Box(Modifier.fillMaxSize().testTag("settings"))
                            }
                        }
                    },
                    arrangement = PageArrangement(keeps = { it == HomeRoute.Settings }),
                )
            }
        }
        waitForIdle()
        return pages
    }

    @Test
    fun aTouchOnTheDoorBuildsThePageOutOfSightAndTheOpeningOnlyMovesIt() = runComposeUiTest {
        var made = 0
        var homeClicks = 0
        val pages = homeAndKeptSettings({ made++ }, { homeClicks++ })
        val door = pages.door(HomeRoute.Settings)
        door.touched()
        waitForIdle()
        assertEquals(1, made, "the touch did not build the page")
        assertFalse(pages.busy, "a page built ahead keeps the frames running")
        onNodeWithTag("settings").assertDoesNotExist()
        onNodeWithTag("home").performClick()
        assertEquals(1, homeClicks, "the page built ahead takes the touches of Home")
        door()
        waitForIdle()
        onNodeWithTag("settings").assertExists()
        assertEquals(1, made, "the opening built the page again")
    }

    @Test
    fun aTapFasterThanAFrameStillMovesAnEmptyPageFirst() = runComposeUiTest {
        var made = 0
        val pages = homeAndKeptSettings({ made++ })
        mainClock.autoAdvance = false
        val door = pages.door(HomeRoute.Settings)
        door.touched()
        door()
        mainClock.advanceTimeByFrame()
        assertEquals(0, made, "the page was built in the frame that mounts it")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(1, made)
    }

    @Test
    fun aTouchOnTheDoorOfAPageThatIsNotKeptBuildsNothing() = runComposeUiTest {
        var made = 0
        val pages = homeAndKeptSettings({ made++ })
        pages.door(HomeRoute.About).touched()
        waitForIdle()
        assertEquals(0, made)
    }

    @Test
    fun aKeptPageOpensAgainAsNewWithoutBeingComposed() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var made = 0
        var leaves = 0
        var homeClicks = 0
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(
                    pages,
                    Motion.route(PAGE_POSITION_THRESHOLD),
                    { route ->
                        NavEntry(route) {
                            if (route == HomeRoute.Home) {
                                Box(Modifier.fillMaxSize().clickable { homeClicks++ }.testTag("home"))
                            } else {
                                remember { made++ }
                                LeaveEffect { leaves++ }
                                SettingsColumn(Modifier) {
                                    Box(Modifier.size(50.dp).testTag("first"))
                                    Box(Modifier.size(50.dp, 4000.dp))
                                    Box(Modifier.size(50.dp).testTag("last"))
                                }
                            }
                        }
                    },
                    arrangement = PageArrangement(keeps = { it == HomeRoute.Settings }),
                )
            }
        }
        pages.open(HomeRoute.Settings)
        waitForIdle()
        val top = onNodeWithTag("first").fetchSemanticsNode().positionInRoot.y
        onNodeWithTag("last").performScrollTo()
        pages.pop()
        waitForIdle()
        assertEquals(1, leaves, "the closed page did not hear that it was left")
        onNodeWithTag("first").assertDoesNotExist()
        onNodeWithTag("home").performClick()
        assertEquals(1, homeClicks, "the kept page takes the touches of Home")

        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        val moving = List(FRAMES) {
            mainClock.advanceTimeByFrame()
            onAllNodesWithTag("first").fetchSemanticsNodes().firstOrNull()?.positionInRoot
        }.filterNotNull()
        assertTrue(moving.isNotEmpty() && moving.first().x > 0f, "the page is not in while it moves: $moving")
        assertEquals(top, moving.first().y, "the page came back scrolled")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(1, made, "the page was composed again")
        assertEquals(1, leaves, "a page that comes back was told it is left")
        pages.open(HomeRoute.About)
        pages.reset(HomePath)
        waitForIdle()
        assertEquals(2, leaves)
    }

    @Test
    fun aFadingPageDrawsItsContentUnderNoAlphaLayer() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                    if (route != HomeRoute.Home) Box(Modifier.fillMaxSize().background(Color.Red).testTag("content"))
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Settings)
        val frames = fadeFrames()
        assertTrue(frames.any { it.first in SEEN..1f - SEEN }, "the page never fades, red per frame: ${frames.map { it.first }}")
        val layered = frames.filter { it.second.isNotEmpty() }
        assertTrue(layered.isEmpty(), "the page draws its content under an alpha layer: ${layered.map { it.first to it.second }}")
    }

    @Test
    fun theHostDrawsNothingOfItsOwnWhilePagesRest() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var hostDraws = 0
        mainClock.autoAdvance = false
        setContent {
            TileTime(DemoClock().now()) {
                Box(
                    Modifier.fillMaxSize().graphicsLayer().drawWithContent {
                        hostDraws++
                        drawContent()
                    },
                ) {
                    PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                        if (route != HomeRoute.Home) Box(Modifier.fillMaxSize().background(Color.Red))
                    }
                }
            }
        }
        pages.open(HomeRoute.Settings)
        val frames = List(REST_FRAMES) {
            mainClock.advanceTimeByFrame()
            pages.busy to hostDraws
        }
        val rest = frames.indexOfFirst { !it.first }
        assertTrue(rest > 0, "the push never rests: ${frames.map { it.first }}")
        val redrawn = frames.drop(rest).map { it.second }.distinct()
        assertEquals(1, redrawn.size, "the host draws again within ${(REST_FRAMES - rest) * FRAME_MS} ms of rest, its draw counts: $redrawn")
    }

    @Test
    fun aBodyThatTakesFramesToComposeCostsThePushTimeNotPlaces() {
        val smooth = pushFrames(mountPeriods = 1)
        for (mount in listOf(2, 3)) {
            val slow = pushFrames(mountPeriods = mount)
            val places = "${slow.map { it.first }} against ${smooth.map { it.first }}"
            val reveals = "${slow.map { it.second }} against ${smooth.map { it.second }}"
            smooth.zip(slow).forEachIndexed { frame, (want, got) ->
                assertEquals(want.first, got.first, PLACE, "a mount of $mount periods moves frame $frame elsewhere: $places")
                val shown = (got.second ?: 0f) >= (want.second ?: 0f) - PLACE
                assertTrue(shown, "a mount of $mount periods reveals frame $frame less than the smooth one: $reveals")
            }
        }
    }

    @Test
    fun aLongFrameThatMountsAPushedPageDelaysItsFirstStepButDoesNotEnlargeIt() {
        val smooth = framesAfterAMountOf(Settle.FIRST_STEP_NANOS)
        val first = smooth.first { it > 0f }
        val oneStep = spring(Settle.FIRST_STEP_NANOS)
        assertEquals(oneStep, first, PLACE, "the first step of a smooth push is not one step of its spring: $smooth")
        for (periods in listOf(2, 3, 4)) {
            val slow = framesAfterAMountOf(Settle.FIRST_STEP_NANOS * periods)
            smooth.zip(slow).forEachIndexed { frame, (want, got) ->
                assertEquals(want, got, SPRING_MS, "a mount frame of $periods periods moves frame $frame elsewhere: $slow against $smooth")
            }
        }
    }

    @Test
    fun theEditorOpenedForAnotherRoomWhileItLeavesComesBackAsOnePageFromWhereItWas() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var nanos = START_NANOS
        fun frames(count: Int) = repeat(count) {
            pages.frame(nanos, null)
            pages.layers.forEach { pages.position(it).mounted = true }
            pages.load(HomeRoute.Editor())?.let { if (it.body) it.composed = true }
            nanos += PERIOD_NANOS
        }
        pages.open(HomeRoute.Editor("a"))
        frames(SETTLE_FRAMES * 2)
        pages.pop()
        frames(LEAVING_FRAMES)
        val left = pages.drawn(HomeRoute.Editor("a"))
        assertTrue(left > 0f && left < 1f, "the editor is not on its way out: $left")
        pages.open(HomeRoute.Editor("b"))
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor("b")), pages.layers.toList(), "the leaving editor stayed as a second page")
        assertEquals(left, pages.drawn(HomeRoute.Editor("b")), "the page jumped when its room changed")
        frames(SETTLE_FRAMES * 2)
        assertEquals(0f, pages.drawn(HomeRoute.Editor("b")))
        assertEquals(pages.entries, pages.layers.toList())
        assertFalse(pages.busy, "the stack never comes to rest")
    }

    @Test
    fun aBackStackThatChangesOnlyTheRoomOfTheEditorSwapsItInPlace() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Editor("a")))
        pages.backStack[1] = HomeRoute.Editor("b")
        pages.sync()
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor("b")), pages.layers.toList())
        assertFalse(pages.moving, "a page moves for a new argument")
    }

    private class Frames(private val pages: PageStack<HomeRoute>) {
        private var nanos = START_NANOS

        fun run(count: Int) = repeat(count) {
            pages.frame(nanos, null)
            pages.layers.forEach {
                pages.position(it).mounted = true
                pages.load(it)?.let { load -> if (load.body) load.composed = true }
            }
            nanos += PERIOD_NANOS
        }
    }

    @Test
    fun aPageThatReplacesTheTopOneComesInOverItAndNotOverThePageBelow() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Editor()))
        val frames = Frames(pages)
        pages.reset(SettingsPath)
        frames.run(LEAVING_FRAMES)
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Editor(), HomeRoute.Settings), pages.layers.toList(), "the home page shows under the way in")
        frames.run(SETTLE_FRAMES * 2)
        assertEquals(pages.entries, pages.layers.toList())
        assertFalse(pages.busy, "the stack never comes to rest")
    }

    @Test
    fun goingBackToThePageBeingReplacedTakesTheNewOneOffIt() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home, HomeRoute.Settings))
        val frames = Frames(pages)
        pages.reset(HomePath + HomeRoute.Editor())
        frames.run(LEAVING_FRAMES)
        val left = pages.drawn(HomeRoute.Editor())
        pages.reset(SettingsPath)
        assertEquals(listOf(HomeRoute.Home, HomeRoute.Settings, HomeRoute.Editor()), pages.layers.toList(), "the old page jumped over the new one")
        assertEquals(left, pages.drawn(HomeRoute.Editor()))
        frames.run(SETTLE_FRAMES * 2)
        assertEquals(pages.entries, pages.layers.toList())
        assertFalse(pages.busy, "the stack never comes to rest")
    }

    @Test
    fun aPushAt60HzMovesAtMostASeventhOfThePageAFrame() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        pages.open(HomeRoute.Settings)
        var nanos = START_NANOS
        val places = List(SETTLE_FRAMES) {
            pages.frame(nanos, null)
            pages.position(HomeRoute.Settings).mounted = true
            pages.load(HomeRoute.Settings)?.let { if (it.body) it.composed = true }
            nanos += PHONE_60_HZ_NANOS
            1f - abs(pages.drawn(HomeRoute.Settings))
        }
        val steps = places.zipWithNext { a, b -> b - a }
        assertTrue(steps.max() <= MAX_60_HZ_STEP, "a push moves ${steps.max()} of the page in one 60 Hz frame: $places")
    }

    private fun spring(nanos: Long): Float = TargetBasedAnimation(Motion.route(PAGE_POSITION_THRESHOLD), Float.VectorConverter, 0f, 1f).getValueFromNanos(nanos)

    private fun framesAfterAMountOf(mountNanos: Long): List<Float> {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        pages.open(HomeRoute.Editor())
        var nanos = START_NANOS
        return List(SETTLE_FRAMES) { frame ->
            pages.frame(nanos, null)
            pages.position(HomeRoute.Editor()).mounted = true
            pages.load(HomeRoute.Editor())?.let { if (it.body) it.composed = true }
            nanos += if (frame == 0) mountNanos else Settle.FIRST_STEP_NANOS
            1f - abs(pages.drawn(HomeRoute.Editor()))
        }
    }

    @Test
    fun aBodyInOnlyAtRestFadesInOverTheSwapOutTimeNotInOneFrame() {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        pages.open(HomeRoute.Editor())
        var nanos = START_NANOS
        val reveals = mutableListOf<Pair<Long, Float>>()
        repeat(SETTLE_FRAMES * 2) {
            pages.frame(nanos, null)
            pages.position(HomeRoute.Editor()).mounted = true
            val progress = 1f - abs(pages.drawn(HomeRoute.Editor()))
            val load = pages.load(HomeRoute.Editor())
            if (load != null && progress == 1f) load.composed = true
            reveals += nanos to (pages.reveal(HomeRoute.Editor(), progress) ?: 0f)
            nanos += PERIOD_NANOS
        }
        val first = reveals.first { it.second > 0f }.first
        val whole = reveals.first { it.second >= 1f }.first
        val fadeMs = (whole - first) / 1_000_000
        val swapOutMs = Motion.swapOut.vectorize(Float.VectorConverter)
            .getDurationNanos(AnimationVector1D(1f), AnimationVector1D(0f), AnimationVector1D(0f)) / 1_000_000
        assertTrue(fadeMs >= swapOutMs - PERIOD_NANOS / 1_000_000, "a body in at rest fades in over $fadeMs ms: $reveals")
        assertTrue(fadeMs <= swapOutMs + PERIOD_NANOS / 1_000_000, "a body in at rest fades in over $fadeMs ms")
    }

    private fun pushFrames(mountPeriods: Int): List<Pair<Float, Float?>> {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        pages.open(HomeRoute.Editor())
        var nanos = START_NANOS
        return List(SETTLE_FRAMES) {
            pages.frame(nanos, null)
            pages.position(HomeRoute.Editor()).mounted = true
            val load = pages.load(HomeRoute.Editor())
            val composing = load != null && load.body && !load.composed
            if (composing) load.composed = true
            nanos += PERIOD_NANOS * if (composing) mountPeriods else 1
            val progress = 1f - abs(pages.drawn(HomeRoute.Editor()))
            progress to pages.reveal(HomeRoute.Editor(), progress)
        }
    }

    @Test
    fun aFadingPageSwapsWithThePageUnderItInPlaceThroughTheSurface() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(
                    pages,
                    Motion.route(PAGE_POSITION_THRESHOLD),
                    { route ->
                        val paint = if (route == HomeRoute.Home) Color.Green else Color.Red
                        NavEntry(route, route.toString()) { Box(Modifier.fillMaxSize().background(paint)) }
                    },
                    color = { Color.White },
                    fades = { it == HomeRoute.Editor() },
                )
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Editor())
        val opening = swapFrames()
        pages.pop()
        val closing = swapFrames()
        for ((name, frames) in listOf("opening" to opening, "closing" to closing)) {
            assertTrue(frames.all { it.homeAt == 0f }, "$name moves the page under: $frames")
            assertTrue(frames.all { it.home < SEEN || it.editor < SEEN }, "$name shows both pages at once: $frames")
            assertTrue(frames.count { it.home in SEEN..1f - SEEN || it.editor in SEEN..1f - SEEN } >= FRAMES, "$name is a cut: $frames")
        }
        assertEquals(1f, opening.last().editor, STEP, "the editor is not in after ${SWAP_FRAMES * FRAME_MS} ms: $opening")
        assertEquals(1f, closing.last().home, STEP, "the room is not back after ${SWAP_FRAMES * FRAME_MS} ms: $closing")
        assertTrue(opening.zipWithNext().all { (a, b) -> b.editor >= a.editor - STEP && b.home <= a.home + STEP }, "the opening goes back: $opening")
        assertTrue(closing.zipWithNext().all { (a, b) -> b.editor <= a.editor + STEP && b.home >= a.home - STEP }, "the closing goes back: $closing")
    }

    @Test
    fun theRoomStaysWholeUntilAFadingPageHasItsContentAndIsNeverSwappedForAnEmptySurface() = runComposeUiTest {
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        var loading by mutableStateOf(true)
        setContent {
            TileTime(DemoClock().now()) {
                PageHost(
                    pages,
                    Motion.route(PAGE_POSITION_THRESHOLD),
                    { route ->
                        val paint = if (route == HomeRoute.Home) Color.Green else Color.Red
                        NavEntry(route, route.toString()) {
                            if (route == HomeRoute.Editor()) PageLoading(loading)
                            Box(Modifier.fillMaxSize().background(paint))
                        }
                    },
                    color = { Color.White },
                    fades = { it == HomeRoute.Editor() },
                )
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
        pages.open(HomeRoute.Editor())
        val waiting = swapFrames()
        assertTrue(waiting.all { it.home >= 1f - STEP }, "the room leaves before the editor has content: $waiting")
        loading = false
        val opening = swapFrames()
        val empty = opening.count { it.home < SEEN && it.editor < SEEN }
        assertTrue(empty <= 2, "$empty frames show neither page: $opening")
        assertEquals(1f, opening.last().editor, STEP, "the editor is not in after ${SWAP_FRAMES * FRAME_MS} ms: $opening")
    }

    private data class SwapFrame(val home: Float, val editor: Float, val homeAt: Float)

    private fun ComposeUiTest.swapFrames(): List<SwapFrame> = List(SWAP_FRAMES) {
        mainClock.advanceTimeByFrame()
        val pixel = onRoot().captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        val home = onAllNodesWithTag("route_Home", useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x
        SwapFrame(home = 1f - pixel.red, editor = 1f - pixel.green, homeAt = home ?: 0f)
    }

    @Test
    fun aPushAndAPopLogTheProgressOfTheirPage() = runComposeUiTest {
        val written = mutableListOf<Triple<FrameAction, List<Float>, List<Float>>>()
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        FrameMarks.motionLog = MotionLog { action, samples ->
            written += Triple(action, samples.values.copyOf(samples.size).toList(), samples.targets.copyOf(samples.size).toList())
        }
        try {
            setContent {
                TileTime(DemoClock().now()) {
                    PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { Box(Modifier.fillMaxSize()) }
                }
            }
            waitForIdle()
            pages.open(HomeRoute.Settings)
            waitForIdle()
            pages.pop()
            waitForIdle()
        } finally {
            FrameMarks.motionLog = null
        }
        val routes = written.filter { it.first == FrameAction.ROUTE_PUSH }
        assertEquals(2, routes.size, "a push and a pop are not two logged episodes: $written")
        val (push, pop) = routes
        assertEquals(0f, push.second.first(), SEEN, "the push does not start away: ${push.second}")
        assertEquals(1f, push.second.last(), "the push does not end at rest: ${push.second}")
        assertTrue(push.third.all { it == 1f }, "the push does not aim at rest: ${push.third}")
        assertTrue(push.second.zipWithNext().all { (a, b) -> b >= a }, "the push goes back: ${push.second}")
        assertEquals(1f, pop.second.first(), SEEN, "the pop does not start at rest: ${pop.second}")
        assertEquals(0f, pop.second.last(), "the pop does not end away: ${pop.second}")
        assertTrue(pop.third.all { it == 0f }, "the pop does not aim away: ${pop.third}")
    }

    private fun ComposeUiTest.fadeFrames(): List<Pair<Float, List<Float>>> = List(SETTLE_FRAMES) {
        mainClock.advanceTimeByFrame()
        val content = onAllNodesWithTag("content", useUnmergedTree = true).fetchSemanticsNodes().lastOrNull()
        val red = onRoot().captureToImage().toPixelMap().let { 1f - it[it.width / 2, it.height * 3 / 8].blue }
        red to alphaLayersOver(content?.layoutInfo)
    }

    private fun alphaLayersOver(content: LayoutInfo?): List<Float> {
        val alphas = mutableListOf<Float>()
        var info = content
        while (info != null) {
            val size = Size(info.width.toFloat(), info.height.toFloat())
            info.getModifierInfo().forEach { modifierInfo ->
                val elements = (modifierInfo.modifier as? InspectableValue)?.inspectableElements?.associate { it.name to it.value }.orEmpty()

                @Suppress("UNCHECKED_CAST")
                val block = elements["block"] as? GraphicsLayerScope.() -> Unit
                val probe = LayerProbe(size).also { block?.invoke(it) }
                val alpha = if (block != null) probe.alpha else elements["alpha"] as? Float ?: 1f
                val strategy = if (block != null) probe.compositingStrategy else elements["compositingStrategy"] as? CompositingStrategy
                if (alpha < 1f && strategy != CompositingStrategy.ModulateAlpha) alphas += alpha
            }
            info = info.parentInfo
        }
        return alphas
    }

    private class LayerProbe(override val size: Size) : GraphicsLayerScope {
        override var scaleX = 1f
        override var scaleY = 1f
        override var alpha = 1f
        override var translationX = 0f
        override var translationY = 0f
        override var shadowElevation = 0f
        override var rotationX = 0f
        override var rotationY = 0f
        override var rotationZ = 0f
        override var cameraDistance = 8f
        override var transformOrigin = TransformOrigin.Center
        override var shape: Shape = RectangleShape
        override var clip = false
        override var compositingStrategy = CompositingStrategy.Auto
        override val density = 1f
        override val fontScale = 1f
    }

    private companion object {
        const val FRAMES = 6
        const val LEAVING_FRAMES = 5
        const val SETTLE_FRAMES = 40
        const val SWAP_FRAMES = 16
        const val SEEN = 0.1f
        const val HALF = 0.5f
        const val STEP = 0.02f
        const val FRAME_MS = 16
        const val REST_FRAMES = 150
        const val PERIOD_NANOS = 8_000_000L
        const val START_NANOS = 1_000_000_000L
        const val PLACE = 0.0005f
        const val PHONE_60_HZ_NANOS = 16_666_667L
        const val MAX_60_HZ_STEP = 0.145f

        // Compose springs play whole milliseconds, so a clock started off that grid moves a frame by up to 1 ms of Motion.route at its fastest.
        const val SPRING_MS = 0.013f
    }
}

@Composable
internal fun TilesReader(onRun: (Boolean) -> Unit) {
    val shown = LocalTilesShown.current.value
    SideEffect { onRun(shown) }
}
