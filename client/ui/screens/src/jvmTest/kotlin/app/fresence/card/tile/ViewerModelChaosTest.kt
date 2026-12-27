@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DOTS
import app.fresence.card.media.viewerEdgeEvents
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.Chaos
import app.fresence.uikit.PhaseLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FlightStage
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class ViewerModelChaosTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val backInput = TestBack()
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }
    private val cards = CardAmbient()
    private var touchText = "the setup"
    private var input = 0
    private var fingerStep = 0f
    private var screen: MediaScreen? = null
    private val logs = mutableMapOf<MediaViewerState, PhaseLog<ViewerPhase, ViewerEvent>>()
    private val closedOn = mutableMapOf<Grid, Int>()
    private val tracks = Grid.entries.flatMap { grid -> grid.colors.indices.map { PageTrack(grid, it) } }
    private var boxes: List<Rect?> = emptyList()
    private val tileBoxes = mutableMapOf<Grid, Rect>()
    private val tileTaps = mutableMapOf<Grid, Offset>()
    private var openBox: Rect? = null
    private lateinit var dir: File

    private enum class Grid(val tag: String, val colors: List<Color>, val place: Place) {
        ROW("row_grid", listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835)), Place(col = 0, row = 0, cols = 2, rows = 1)),
        DETAIL("detail_grid", listOf(Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFFFB8C00)), Place(col = 0, row = 0, cols = 2, rows = 2)),
        ;

        val first get() = entries.takeWhile { it != this }.sumOf { it.colors.size }
    }

    private class PageTrack(val grid: Grid, val page: Int) {
        val name = "the ${grid.name.lowercase()} page $page"
        private var last: Rect? = null
        private var lastAt = 0L
        private var lastPanned = false
        private val steps = mutableListOf<Float?>()
        private val where = mutableListOf<String>()
        private val inputs = mutableListOf<Int>()
        private val fingerSteps = mutableListOf<Float>()
        private var checked = 0

        fun add(rect: Rect?, at: Long, density: Float, input: Int, fingerStep: Float, panned: Boolean, label: String) {
            val before = last
            val frames = ((at - lastAt).toFloat() / FRAME_MS).coerceAtLeast(1f)
            steps += if (before == null || rect == null || panned && lastPanned) {
                null
            } else {
                maxOf(abs(rect.left - before.left), abs(rect.top - before.top), abs(rect.right - before.right), abs(rect.bottom - before.bottom)) / density /
                    frames
            }
            where += "$label: $before -> $rect"
            inputs += input
            fingerSteps += fingerStep / density
            last = rect
            lastAt = at
            lastPanned = panned
        }

        fun jump(): String? {
            val newest = steps.lastIndex
            for (i in checked until newest) {
                if (i == 0 || inputs[i - 1] != inputs[i] || inputs[i + 1] != inputs[i]) continue
                val step = steps[i] ?: continue
                if (step <= fingerSteps[i] + FINGER_SLACK_DP) continue
                val around = listOf(steps[i - 1] ?: continue, steps[i + 1] ?: continue)
                jumpProblem(name, listOf(step), referenceSteps = around)?.let { return "$it; ${where.subList(i - 1, i + 2).joinToString("; ")}" }
            }
            checked = newest.coerceAtLeast(0)
            return null
        }
    }

    @BeforeTest
    fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "viewer-model-chaos-${ProcessHandle.current().pid()}").apply { mkdirs() }
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .build()
        }
    }

    @AfterTest
    fun tearDown() {
        logs.values.forEach { it.close() }
        SingletonImageLoader.reset()
    }

    @Test
    fun opensPagesDragsClosesAndTapsAnotherViewerInRandomOrderMoveOnlyAlongPhaseEdgesAndNeverJumpThePageRect() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches * SLOW_FACTOR)) { storm(touches) }
    }

    @Test
    fun aDoubleTapDuringTheOpenFlightDoesNotPopThePhotoOutlineWhenTheFlightLands() = runSkikoComposeUiTest(PhoneWindow) {
        openGrids()
        input++
        touchText = "a double tap while the detail viewer flies open"
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.DETAIL)) }
        repeat(FLIGHT_FRAMES_BEFORE_DOUBLE_TAP) { sampleFrame() }
        onRoot().performTouchInput { doubleClick(center) }
        repeat(SETTLE_FRAMES) { sampleFrame() }
        checkTouch(touchText)
    }

    @Test
    fun aTapOnAnotherTileWhileTheViewerReturnsOpensThatViewerAtOnce() = runSkikoComposeUiTest(PhoneWindow) {
        openGrids()
        val media = checkNotNull(screen)
        input++
        touchText = "the row viewer opens"
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.ROW)) }
        repeat(SETTLE_FRAMES) { sampleFrame() }
        input++
        touchText = "back, then a tap on the detail tile while the row viewer returns"
        backInput.back()
        repeat(RETURN_FRAMES_BEFORE_TAP) { sampleFrame() }
        val row = media.opened.single { gridOf(it) == Grid.ROW }
        assertTrue(row.phase is ViewerPhase.Closing, "$touchText: the row viewer is ${row.phase} when the detail tile is tapped")
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.DETAIL)) }
        sampleFrame()
        val detail = media.opened.firstOrNull { gridOf(it) == Grid.DETAIL }
        assertTrue(detail?.phase is ViewerPhase.Opening, "$touchText: the detail viewer is ${detail?.phase}, viewers ${media.opened.map { it.phase }}")
        repeat(SETTLE_FRAMES) { sampleFrame() }
        checkTouch(touchText)
        assertEquals(listOf(Grid.DETAIL), media.opened.filter { it.phase is ViewerPhase.Open }.map { gridOf(it) }, "$touchText: the viewer that rests open")
    }

    @Test
    fun aTapOnAnotherTileWhileADraggedViewerClosesKeepsTheClosingOverlayUntilItLands() = runSkikoComposeUiTest(PhoneWindow) {
        openGrids()
        val media = checkNotNull(screen)
        input++
        touchText = "the row viewer opens"
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.ROW)) }
        repeat(SETTLE_FRAMES) { sampleFrame() }
        input++
        touchText = "a page swipe, then a drag down on the row viewer while the pager moves"
        val from = Offset(PhoneWindow.width / 2, PhoneWindow.height / 2)
        onRoot().performTouchInput { down(from) }
        repeat(PAGE_SWIPE_FRAMES) {
            onRoot().performTouchInput { moveBy(Offset(-PAGE_SWIPE_STEP, 0f), delayMillis = FRAME_MS) }
            waitForIdle()
        }
        onRoot().performTouchInput { up() }
        sampleFrame()
        onRoot().performTouchInput { down(from) }
        sample()
        repeat(DRAG_DOWN_FRAMES) {
            onRoot().performTouchInput { moveBy(Offset(0f, DRAG_DOWN_STEP), delayMillis = FRAME_MS) }
            waitForIdle()
            sample()
        }
        onRoot().performTouchInput { up() }
        sampleFrame()
        val row = media.opened.single { gridOf(it) == Grid.ROW }
        val closing = row.phase
        assertTrue(closing is ViewerPhase.Closing && closing.dragged, "$touchText: the row viewer is ${row.phase}")
        input++
        touchText = "a tap on the detail tile while the dragged row viewer closes"
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.DETAIL)) }
        sampleFrame()
        assertTrue(row.phase is ViewerPhase.Closing, "$touchText: the row viewer is ${row.phase}, viewers ${media.opened.map { it.phase }}")
        assertEquals(2, media.opened.count { it.phase.fullScreen }, "$touchText: viewers ${media.opened.map { it.phase }}")
        checkTouch(touchText)
        repeat(SETTLE_FRAMES) { sampleFrame() }
        checkTouch(touchText)
        assertEquals(listOf(Grid.DETAIL), media.opened.filter { it.phase is ViewerPhase.Open }.map { gridOf(it) }, "$touchText: the viewer that rests open")
    }

    private fun ComposeUiTest.storm(touches: Int) {
        openGrids()
        val media = checkNotNull(screen)
        val run = chaos(SEED, touches, Kinds, logSize = LOG_SIZE) {
            val shown = media.opened.firstOrNull { it.phase.showing }
            val closing = media.opened.filter { it.phase is ViewerPhase.Closing }
            input++
            touchText = "touch $touch of seed $seed"
            when (random.nextInt(INPUT_KINDS)) {
                0, 1 -> tapTile(Grid.entries.random(random))
                2 -> {
                    val other = closing.firstOrNull()?.let { gridOf(it) }?.let { busy -> Grid.entries.first { it != busy } }
                    tapTile(other ?: Grid.entries.random(random))
                }
                3, 4 -> {
                    played(
                        when {
                            media.opened.any { it.phase is ViewerPhase.Opening } -> "page during the flight"
                            shown != null -> "page on screen"
                            else -> "swipe over the card"
                        },
                    )
                    val width = PhoneWindow.width * (MIN_PAGE_SWIPE + (MAX_PAGE_SWIPE - MIN_PAGE_SWIPE) * random.nextFloat())
                    drag(Offset(if (random.nextBoolean()) width else -width, 0f), random.nextInt(MIN_DRAG_FRAMES, MAX_DRAG_FRAMES + 1))
                }
                5 -> {
                    played("drag down")
                    val height = PhoneWindow.height * (MIN_DRAG_DOWN + (MAX_DRAG_DOWN - MIN_DRAG_DOWN) * random.nextFloat())
                    drag(Offset(0f, height), random.nextInt(MIN_DRAG_FRAMES, MAX_DRAG_FRAMES + 1))
                }
                6 -> {
                    val close = onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).fetchSemanticsNodes().lastOrNull()
                    if (close == null) {
                        back()
                    } else {
                        played("close button")
                        note("$touchText: close button")
                        onRoot().performTouchInput { click(close.boundsInRoot.center) }
                        sampleFrame()
                    }
                }
                7 -> back()
                else -> if (shown == null) {
                    tapTile(Grid.entries.random(random))
                } else {
                    played("zoom")
                    note("$touchText: double tap on the shown viewer")
                    onRoot().performTouchInput { doubleClick(center) }
                    sampleFrame()
                }
            }
            pause(MAX_PAUSE_FRAMES) { sample() }
            checkTouch(what())
            val settled =
                random.nextInt(SETTLE_ONE_IN) == 0 && settle({ boxes to media.opened.map { it.phase } }, idle = { atRest(media) }, each = { sample() })
            if (settled) assertAtRest(media, what())
            settled
        }
        closeAll(media)
        touchText = "the final rest of seed ${run.seed}"
        assertAtRest(media, touchText)
        assertTrue(media.opened.isEmpty(), "$touchText: viewers left after every close: ${media.opened.map { it.phase }}")
    }

    private fun Chaos.tapTile(grid: Grid) {
        val media = checkNotNull(screen)
        val own = media.opened.firstOrNull { gridOf(it) == grid }
        played(
            when {
                own?.phase is ViewerPhase.Closing -> "reopen a closing viewer"
                media.opened.any { it.phase is ViewerPhase.Closing } -> "tap another viewer while one closes"
                media.opened.any { it.phase.showing } -> "tap over a shown viewer"
                else -> "open"
            },
        )
        touchText += ", tap on the ${grid.name.lowercase()} tile"
        note("$touchText with ${media.opened.map { it.phase }}")
        val at = tileTaps.getValue(grid)
        test.onRoot().performTouchInput { click(at) }
        test.sampleFrame()
    }

    private fun Chaos.back() {
        played("back")
        touchText += ", back"
        note("$touchText with ${checkNotNull(screen).opened.map { it.phase }}")
        backInput.back()
        test.sampleFrame()
    }

    private fun Chaos.drag(by: Offset, frames: Int) {
        touchText += ", drag by $by in $frames frames"
        note("$touchText with ${checkNotNull(screen).opened.map { it.phase }}")
        val from = Offset(PhoneWindow.width / 2, PhoneWindow.height / 2)
        test.onRoot().performTouchInput { down(from) }
        test.sample()
        val step = by / frames.toFloat()
        fingerStep = step.getDistance()
        repeat(frames) {
            val before = test.mainClock.currentTime
            test.onRoot().performTouchInput { moveBy(step, delayMillis = FRAME_MS) }
            val passed = test.mainClock.currentTime - before
            if (passed < FRAME_MS) test.mainClock.advanceTimeBy(FRAME_MS - passed)
            test.waitForIdle()
            test.sample()
        }
        test.onRoot().performTouchInput { up() }
        test.sampleFrame()
        test.sampleFrame()
        fingerStep = 0f
    }

    private fun ComposeUiTest.sampleFrame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
        sample()
    }

    private fun ComposeUiTest.sample() {
        val media = checkNotNull(screen)
        media.opened.forEach(::watch)
        val strips = onAllNodesWithTag(VIEWER_DOTS).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }
        boxes = pageBoxes(onRoot().captureToImage().toPixelMap(), strips)
        val label = "$touchText at ${mainClock.currentTime} ms, viewers ${media.opened.map { it.phase }}"
        val panned = Grid.entries.associateWith { grid -> media.opened.any { gridOf(it) == grid && it.phase.settledOnScreen && it.zoom.zoomed } }
        tracks.forEachIndexed { i, track -> track.add(boxes[i], mainClock.currentTime, density.density, input, fingerStep, panned.getValue(track.grid), label) }
        val showing = media.opened.count { it.phase.showing }
        assertTrue(showing <= 1, "$label: $showing viewers are open or opening in one frame")
    }

    private fun watch(viewer: MediaViewerState) {
        if (viewer in logs) return
        val log = PhaseLog<ViewerPhase, ViewerEvent>(ViewerPhase::on) { touchText }
        logs[viewer] = log
        log.watch({ viewer.phase }, ::viewerEdgeEvents) { entry ->
            val closing = entry.new as? ViewerPhase.Closing ?: return@watch
            gridOf(viewer)?.let { closedOn[it] = closing.page }
        }
    }

    private fun gridOf(viewer: MediaViewerState): Grid? = Grid.entries.firstOrNull { it.colors.size == viewer.pager.pageCount }

    private fun ComposeUiTest.checkTouch(what: String) {
        val media = checkNotNull(screen)
        sampleFrame()
        waitForIdle()
        val full = media.opened.count { it.phase.fullScreen }
        for ((viewer, log) in logs) {
            log.check { phase ->
                val stage = viewer.flight.stage
                if (viewer in media.opened && stage !in phase.flightStages(viewer)) "the flight at ${viewer.flight.p} in stage $stage" else null
            }
        }
        val overlays = onAllNodesWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(full, overlays, "$what: ${media.opened.map { it.phase }} compose $overlays overlays")
        tracks.firstNotNullOfOrNull { it.jump() }?.let { fail("$what: $it") }
    }

    private fun ViewerPhase.flightStages(viewer: MediaViewerState): Set<FlightStage> = when (this) {
        ViewerPhase.Closed -> setOf(FlightStage.AtOrigin)
        is ViewerPhase.Opening -> setOf(FlightStage.Opening)
        is ViewerPhase.Open, is ViewerPhase.Paging -> setOf(FlightStage.OnScreen)
        is ViewerPhase.Closing ->
            if (viewer.zoom.pose.scale > 1f || viewer.zoom.running) setOf(FlightStage.Closing, FlightStage.OnScreen) else setOf(FlightStage.Closing)
    }

    private fun atRest(media: MediaScreen) = media.opened.all { viewer ->
        val phase = viewer.phase
        (phase is ViewerPhase.Open || phase == ViewerPhase.Closed) && !viewer.zoom.running && !viewer.pager.isScrollInProgress &&
            viewer.flight.stage.let { it == FlightStage.OnScreen || it == FlightStage.AtOrigin }
    }

    private fun ComposeUiTest.assertAtRest(media: MediaScreen, what: String) {
        checkTouch(what)
        val phases = media.opened.map { it.phase }
        assertTrue(phases.all { it is ViewerPhase.Open || it == ViewerPhase.Closed }, "$what: a viewer rests mid-move: $phases")
        val open = media.opened.filter { it.phase is ViewerPhase.Open }
        assertTrue(open.size <= 1, "$what: ${open.size} viewers rest open")
        val viewer = open.singleOrNull()
        if (viewer != null) {
            val grid = checkNotNull(gridOf(viewer))
            val page = (viewer.phase as ViewerPhase.Open).page
            assertEquals(0f, viewer.pager.currentPageOffsetFraction, "$what: the open viewer rests between pages")
            assertEquals(page, viewer.pager.currentPage, "$what: the phase names page $page, the pager rests on ${viewer.pager.currentPage}")
            if (!viewer.zoom.zoomed) assertNear(openBox, boxes[grid.first + page], "$what: the open ${grid.name.lowercase()} page $page")
            return
        }
        for (grid in Grid.entries) {
            val shown = grid.colors.indices.filter { boxes[grid.first + it] != null }
            assertEquals(1, shown.size, "$what: the ${grid.name.lowercase()} tile shows pages $shown")
            closedOn[grid]?.let { page ->
                assertEquals(page, shown.single(), "$what: the ${grid.name.lowercase()} viewer closed on page $page, its tile shows ${shown.single()}")
            }
            assertNear(tileBoxes.getValue(grid), boxes[grid.first + shown.single()], "$what: the ${grid.name.lowercase()} tile")
        }
    }

    private fun assertNear(expected: Rect?, actual: Rect?, what: String) {
        val near = expected != null && actual != null &&
            maxOf(abs(expected.left - actual.left), abs(expected.top - actual.top), abs(expected.right - actual.right), abs(expected.bottom - actual.bottom)) <=
            REST_SLACK_PX
        assertTrue(near, "$what rests at $actual, not at $expected")
    }

    private fun ComposeUiTest.closeAll(media: MediaScreen) {
        repeat(CLOSE_ROUNDS) {
            if (media.opened.none { it.phase.showing } && atRest(media)) return@repeat
            input++
            touchText = "the final close"
            backInput.back()
            repeat(SETTLE_FRAMES) { sampleFrame() }
        }
        repeat(SETTLE_FRAMES) { sampleFrame() }
    }

    private fun pageBoxes(image: PixelMap, strips: List<Rect>): List<Rect?> {
        val count = PageColors.size
        val left = IntArray(count) { Int.MAX_VALUE }
        val top = IntArray(count) { Int.MAX_VALUE }
        val right = IntArray(count) { -1 }
        val bottom = IntArray(count) { -1 }
        val buffer = image.buffer
        for (y in 0 until image.height) {
            val row = image.bufferOffset + y * image.stride
            for (x in 0 until image.width) {
                val argb = buffer[row + x]
                val near = RedNear[argb shr 16 and 0xFF] and GreenNear[argb shr 8 and 0xFF] and BlueNear[argb and 0xFF]
                if (near == 0) continue
                if (strips.any { Offset(x.toFloat(), y.toFloat()) in it }) continue
                val i = near.countTrailingZeroBits()
                if (x < left[i]) left[i] = x
                if (x > right[i]) right[i] = x
                if (y < top[i]) top[i] = y
                if (y > bottom[i]) bottom[i] = y
            }
        }
        return (0 until count).map { i -> if (right[i] < 0) null else Rect(left[i].toFloat(), top[i].toFloat(), right[i] + 1f, bottom[i] + 1f) }
    }

    private fun photos(grid: Grid) = grid.colors.mapIndexed { i, color ->
        val id = "${grid.name.lowercase()}_$i"
        val file = File(dir, "$id.jpg").apply {
            Surface.makeRasterN32Premul(PHOTO_WIDTH, PHOTO_HEIGHT).use { surface ->
                surface.canvas.clear(color.toArgb())
                writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
            }
        }
        photoOf(id, start + 1.hours, start - (grid.colors.size - i).hours / 60).toShot(file.path)
    }

    private fun ComposeUiTest.openGrids() {
        val items = Grid.entries.associateWith { photos(it) }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(backInput)
                    onDispose { dispatcher.removeInput(backInput) }
                }
                TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme(lightColorScheme(primary = Color.Black)) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            WithFullScreen(true) {
                                LocalMediaScreen.current?.let { media ->
                                    screen = media
                                    LaunchedEffect(media) { snapshotFlow { media.opened.toList() }.collect { it.forEach(::watch) } }
                                }
                                Column {
                                    for (grid in Grid.entries) {
                                        val shots = items.getValue(grid)
                                        CardGrid(
                                            listOf(tile(WidgetKind.PHOTOS, grid.place)).views(elements { photo(shots.last().photo) }),
                                            if (grid == Grid.ROW) GridKind.ROW else GridKind.DETAIL,
                                            shots.last().file,
                                            null,
                                            Modifier.testTag(grid.tag),
                                            series = TileSeries(shots, emptySet(), onShare = {}),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        repeat(SETTLE_FRAMES) { sampleFrame() }
        for (grid in Grid.entries) {
            val bounds = onNodeWithTag(grid.tag).fetchSemanticsNode().boundsInRoot
            tileTaps[grid] = onAllNodesWithContentDescription(PHOTO_TILE).fetchSemanticsNodes().map { it.boundsInRoot.center }.first { bounds.contains(it) }
            val page = grid.colors.indices.single { boxes[grid.first + it] != null }
            tileBoxes[grid] = checkNotNull(boxes[grid.first + page])
            closedOn[grid] = page
        }
        input++
        onRoot().performTouchInput { click(tileTaps.getValue(Grid.ROW)) }
        repeat(SETTLE_FRAMES) { sampleFrame() }
        openBox = checkNotNull(boxes[Grid.ROW.first + closedOn.getValue(Grid.ROW)]) { "the row viewer opens on the page of its tile" }
        input++
        backInput.back()
        repeat(SETTLE_FRAMES) { sampleFrame() }
        touchText = "the setup rest"
        assertAtRest(checkNotNull(screen), touchText)
    }

    private companion object {
        val PageColors = Grid.entries.flatMap { it.colors }.map { it.toArgb() }
        val RedNear = targetsNear(shift = 16)
        val GreenNear = targetsNear(shift = 8)
        val BlueNear = targetsNear(shift = 0)

        fun targetsNear(shift: Int) = IntArray(256) { value ->
            PageColors.indices.fold(0) { bits, i -> if (abs(value - (PageColors[i] shr shift and 0xFF)) <= COLOR_SLACK) bits or (1 shl i) else bits }
        }

        const val FLIGHT_FRAMES_BEFORE_DOUBLE_TAP = 12
        const val RETURN_FRAMES_BEFORE_TAP = 4
        const val PAGE_SWIPE_FRAMES = 3
        const val PAGE_SWIPE_STEP = 45f
        const val DRAG_DOWN_FRAMES = 5
        const val DRAG_DOWN_STEP = 10.84f
        const val SEED = 20261218
        const val TOUCHES = 80
        const val SLOW_FACTOR = 6
        const val LOG_SIZE = 16
        const val INPUT_KINDS = 9
        const val MAX_PAUSE_FRAMES = 24
        const val SETTLE_ONE_IN = 3
        const val SETTLE_FRAMES = 60
        const val CLOSE_ROUNDS = 4
        const val FRAME_MS = 16L
        const val MIN_DRAG_FRAMES = 3
        const val MAX_DRAG_FRAMES = 9
        const val MIN_PAGE_SWIPE = 0.2f
        const val MAX_PAGE_SWIPE = 0.8f
        const val MIN_DRAG_DOWN = 0.05f
        const val MAX_DRAG_DOWN = 0.4f
        const val COLOR_SLACK = 10
        const val REST_SLACK_PX = 1.5f
        const val FINGER_SLACK_DP = 1f
        const val PHOTO_WIDTH = 400
        const val PHOTO_HEIGHT = 300
        const val PHOTO_TILE = "Photo"
        val Kinds = listOf(
            "open",
            "tap another viewer while one closes",
            "reopen a closing viewer",
            "tap over a shown viewer",
            "page during the flight",
            "page on screen",
            "swipe over the card",
            "drag down",
            "close button",
            "back",
            "zoom",
        )
    }
}
