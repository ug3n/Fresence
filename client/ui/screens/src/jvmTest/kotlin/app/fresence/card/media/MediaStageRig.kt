@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WithFullScreen
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.on
import app.fresence.card.tile.photoOf
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.rows
import app.fresence.card.tile.shot
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.card.tile.toShot
import app.fresence.card.tile.views
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.media.ViewerEvent
import app.fresence.media.ViewerPhase
import app.fresence.media.on
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.assertTicksSpaced
import app.fresence.ui.app.back
import app.fresence.ui.editor.height
import app.fresence.uikit.BackHandler
import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticClass
import app.fresence.uikit.HapticEngine
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.PhaseLog
import app.fresence.uikit.Twitch
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.position
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FlightStage
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
abstract class MediaStageRig {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    protected val rich = mutableListOf<Haptic>()
    protected val phases = mutableListOf<ViewerPhase>()
    protected var touchText = "the open"
    private val moves = PhaseLog<ViewerPhase, ViewerEvent>(ViewerPhase::on) { touchText }
    protected var screen: MediaScreen? = null
    private val backInput = TestBack()
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }
    protected var pageBacks = 0
    private var openedItems = 0
    protected var touchSlop = 0f
    private lateinit var dir: File
    protected var now: () -> Long = { 0L }
    private val tickTimes = mutableListOf<Long>()
    private val haptics = Haptics(
        object : HapticEngine {
            override val deviceClass = HapticClass.ON_OFF

            override fun play(haptic: Haptic): Boolean {
                rich += haptic
                if (haptic.token.frequent) tickTimes += now()
                return false
            }

            override fun stop() = Unit
        },
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
        },
    ) { now() }

    @BeforeTest
    fun setUpImages() {
        dir = File(System.getProperty("java.io.tmpdir"), "media-chaos-${ProcessHandle.current().pid()}").apply { mkdirs() }
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .build()
        }
    }

    @AfterTest
    fun tearDown() {
        moves.close()
        SingletonImageLoader.reset()
    }

    private val watched = mutableSetOf<MediaViewerState>()

    private fun watch(viewer: MediaViewerState) {
        if (watched.add(viewer)) moves.watch({ viewer.phase }, ::viewerEdgeEvents)
    }

    protected fun ComposeUiTest.twitchyViewer(touches: Int, seedOf: Int = SEED, regression: Boolean = false) {
        now = { mainClock.currentTime }
        openSeries()
        reopen()
        val mediaFrame = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val restTop = checkNotNull(photoTop()) { "the viewer opens on a photo" }
        val restControls = bottomControls()
        var controlsChecked = 0
        val restSegments = checkNotNull(segments()) { "the viewer opens with its segments" }
        val seed = twitchySeed(seedOf)
        val random = Random(seed)
        val slack = density.density / PhoneWindow.width
        val ticks = listOf(Haptic.SWIPE_ARMED, Haptic.SWIPE_DISARMED)
        val landings = mutableMapOf("stayed" to 0, "stepped" to 0, "closed" to 0, "pinched" to 0)
        var previous = ""
        repeat(touches) { touch ->
            touchText = "touch $touch of seed $seed"
            val media = checkNotNull(screen)
            val viewer = media.opened.first()
            val begun = viewer.screenPager?.takeIf { phases.last() is ViewerPhase.Open }?.position
            val ticked = rich.size
            val bottom = bottomControls()
            val samples = mutableListOf<Map<String, Rect>>()
            val gesture = twitch(onRoot(), random, PhoneWindow.width * REACH, each = {
                if (viewer.phase is ViewerPhase.Open || viewer.phase is ViewerPhase.Paging) {
                    samples += bottomControls()
                    segments()?.let { assertEquals(restSegments, it, "touch $touch moves the segments (the touch before: $previous)") }
                }
            })
            if (gesture.sideways && begun != null && bottom == restControls) {
                controlsChecked++
                samples.filter { it.isNotEmpty() }.forEach {
                    assertEquals(bottom, it, "touch $touch moves the bottom controls: ${gesture.text} (the touch before: $previous)")
                }
            }
            val pager = viewer.screenPager
            val released = pager?.position
            val what = "touch $touch of seed $seed, ${gesture.text}, let go at $released (the touch before: $previous)"
            val between = if (released == null) null else (floor(released) - slack)..(ceil(released) + slack)
            repeat(random.nextInt(0, MAX_WAIT_FRAMES)) {
                frame()
                val at = pager?.position
                if (between != null && at != null) assertTrue(at in between, "$what passes the pages beside $released: $at is outside $between")
            }
            var landedOn: Int? = null
            if (pager != null && released != null && !pager.isScrollInProgress && phases.last() is ViewerPhase.Open) {
                val page = pager.settledPage
                landedOn = page
                assertTrue(page == floor(released).toInt() || page == ceil(released).toInt(), "$what lands on page $page")
                val travel = released - (begun ?: released)
                if (begun != null && begun == floor(begun) && abs(travel) > COMMITS + COMMIT_SLACK && gesture.neverTurnsBack(travel)) {
                    assertEquals(sign(travel), sign(page - begun), "$what lands against a pull of $travel pages that never turned back")
                }
            }
            val top = photoTop()
            val pageBeforeFrame = viewer.screenPager?.position
            frame()
            val shot = photoShot()
            val later = shot.top
            val phase = phases.last()
            val shown = viewer.screenPager
            val idle =
                !viewer.zoom.running && phase is ViewerPhase.Open && shown != null && shown.position == pageBeforeFrame && !shown.isScrollInProgress &&
                    !media.flying &&
                    viewer.phase.showing &&
                    top == later
            if (phase is ViewerPhase.Open && shown != null && !shown.isScrollInProgress && shown.currentPageOffsetFraction == 0f) {
                assertDotsName(shown, "touch $touch of seed $seed: dots name the previous post on landing")
            }
            if (idle) {
                checkNotNull(shown)
                assertEquals(0f, shown.currentPageOffsetFraction, "$what rests between pages")
                assertDotsName(shown, "$what: dots disagree")
                assertEquals(shown.currentPage, phase.page, "$what: the model says page ${phase.page}, the pager rests on ${shown.currentPage}")
                val pose = viewer.zoom.pose
                if (!viewer.zoom.running) {
                    assertTrue(pose.scale in 1f..4f, "$what rests at scale ${pose.scale}")
                    val bounds = mediaFrame
                    assertTrue(abs(pose.offset.x) <= bounds.width * (pose.scale - 1f) / 2f + REST_SLACK_PX, "$what rests past the horizontal media edge: $pose")
                    assertTrue(abs(pose.offset.y) <= bounds.height * (pose.scale - 1f) / 2f + REST_SLACK_PX, "$what rests past the vertical media edge: $pose")
                }
                if (!viewer.zoom.zoomed) {
                    assertTrue(abs(later!! - restTop) <= REST_SLACK_PX, "$what rests half dismissed at $later, the viewer rests at $restTop")
                }
                assertTrue(
                    shot.centre.near(PhotoColors[shown.currentPage]),
                    "$what shows another photo than page ${shown.currentPage}, zoom ${viewer.zoom.pose}, settling ${viewer.zoom.running}",
                )
            }
            val closed = phase !is ViewerPhase.Open && phase !is ViewerPhase.Paging
            if (begun != null && landedOn != null) landings.merge(if (landedOn.toFloat() == begun) "stayed" else "stepped", 1, Int::plus)
            if (begun != null && closed) landings.merge("closed", 1, Int::plus)
            if (gesture.text.contains("second finger")) landings.merge("pinched", 1, Int::plus)
            val swipeTicks = rich.drop(ticked).filter { it in ticks }
            assertEquals(List(swipeTicks.size) { ticks[it % 2] }, swipeTicks, "$what ticks armed and disarmed in turn")
            previous = gesture.text
            checkMoves()
            touchText = "the reopen after touch $touch of seed $seed"
            if (phases.last() is ViewerPhase.Closed) {
                reopen()
            } else if (viewer.zoom.zoomed && touch % ZOOM_OUT_EVERY == 0) {
                onRoot().performTouchInput { doubleClick(Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)) }
                repeat(SETTLE_FRAMES) { frame() }
            }
        }
        assertTicksSpaced(tickTimes, HapticClass.ON_OFF, "seed $seed")
        if (regression) return
        assertTrue(controlsChecked > 0, "no sideways touch began with the bottom controls at rest, seed $seed")
        if (seed == seedOf) {
            assertTrue(
                landings.filterKeys {
                    it != "closed"
                }.values.all { it >= MIN_LANDINGS },
                "every non-dismiss branch is played; the final drag checks dismiss: $landings",
            )
        }
        mainClock.autoAdvance = true
        repeat(SETTLE_FRAMES) { frame() }
        val last = phases.last()
        assertTrue(
            last is ViewerPhase.Open || last is ViewerPhase.Closed,
            "the viewer rests open or closed: $phases",
        )
        if (last is ViewerPhase.Open && checkNotNull(screen).opened.isNotEmpty()) {
            if (!checkNotNull(screen).opened.first().zoom.zoomed) assertEquals(restTop, photoTop(), "the viewer rests half dismissed")
            assertEquals(0f, checkNotNull(checkNotNull(screen).opened.first().screenPager).currentPageOffsetFraction)
        }
        if (phases.last() is ViewerPhase.Closed) {
            reopen()
        }
        val finalViewer = checkNotNull(screen).opened.first()
        if (finalViewer.zoom.zoomed) {
            onRoot().performTouchInput { doubleClick(Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f)) }
            repeat(SETTLE_FRAMES) { frame() }
        }
        onRoot().performTouchInput {
            swipe(Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.4f), Offset(PhoneWindow.width / 2, PhoneWindow.height * 0.85f), 300)
        }
        repeat(SETTLE_FRAMES) { frame() }
        assertTrue(phases.last() is ViewerPhase.Closed, "drag down still closes after seed $seed")
        checkMoves()
        assertTrue(moves.entries.any { it.new is ViewerPhase.Closing }, "the phase log saw no close: ${moves.entries.size} moves")
    }

    protected fun ComposeUiTest.twitchyOpenFlight(touches: Int) {
        now = { mainClock.currentTime }
        openSeries()
        reopen()
        val restTop = checkNotNull(photoTop()) { "the viewer opens on a photo" }
        pressClose()
        repeat(SETTLE_FRAMES) { frame() }
        val media = checkNotNull(screen)
        val run = chaos(FLIGHT_SEED, touches, listOf("closed", "stayed open"), minPlayed = 0) {
            touchText = "touch $touch of seed $seed"
            onNodeWithContentDescription(PHOTO_TILE).performTouchInput { click() }
            pause(OPEN_FLIGHT_FRAMES)
            note("caught the open flight: ${media.flying}")
            twitch(onRoot(), PhoneWindow.width * REACH)
            val rested = settle({ photoTop() to phases.last() }, idle = {
                !media.flying &&
                    media.opened.firstOrNull()?.screenPager?.isScrollInProgress != true
            })
            assertTrue(rested, "${what()}: the viewer never rests")
            checkMoves()
            when (val phase = phases.last()) {
                is ViewerPhase.Open -> {
                    played("stayed open")
                    val top = checkNotNull(photoTop()) { "${what()}: the open viewer shows no photo" }
                    if (!media.opened.first().zoom.zoomed) {
                        assertTrue(
                            abs(top - restTop) <= REST_SLACK_PX,
                            "${what()}: the viewer rests half dismissed at $top, open at $restTop",
                        )
                    }
                    pressClose()
                    repeat(SETTLE_FRAMES) { frame() }
                    assertTrue(phases.last() is ViewerPhase.Closed, "${what()}: the close button leaves the viewer ${phases.last()}")
                }
                ViewerPhase.Closed -> played("closed")
                else -> fail("${what()}: the viewer rests at $phase")
            }
            true
        }
        if (run.fixed) assertTrue(run.count("closed") >= MIN_LANDINGS && run.count("stayed open") >= MIN_LANDINGS, "seed ${run.seed} plays both landings")
    }

    // A move made after the frame composed reaches the overlay on the next composition, so the check waits for it.
    private fun ComposeUiTest.checkMoves() {
        waitForIdle()
        val media = checkNotNull(screen)
        val viewer = media.opened.firstOrNull()
        moves.check { moved ->
            val phase = viewer?.phase ?: moved
            val hosted = onAllNodesWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            val stage = viewer?.flight?.stage
            when {
                hosted != phase.fullScreen -> "the overlay composed: $hosted"
                stage != null && stage != phase.flightStage -> "the flight at ${viewer.flight.p} in stage $stage"
                else -> null
            }
        }
    }

    private val ViewerPhase.flightStage: FlightStage get() = when (this) {
        ViewerPhase.Closed -> FlightStage.AtOrigin
        is ViewerPhase.Opening -> FlightStage.Opening
        is ViewerPhase.Open, is ViewerPhase.Paging -> FlightStage.OnScreen
        is ViewerPhase.Closing -> FlightStage.Closing
    }

    private class TileLook(val closeTop: Float?, val photo: Rect?) {
        fun sameAs(other: TileLook) = closeTop.near(other.closeTop) && photo.near(other.photo)

        private fun Float?.near(other: Float?) = if (this == null || other == null) this == other else abs(this - other) < TILE_STILL_PX

        private fun Rect?.near(other: Rect?) = if (this == null || other == null) {
            this == other
        } else {
            top.near(other.top) && bottom.near(other.bottom) && left.near(other.left) && right.near(other.right)
        }
    }

    private fun ComposeUiTest.tileLook(): TileLook = run {
        TileLook(
            onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top,
            onAllNodesWithContentDescription(PHOTO_TILE).fetchSemanticsNodes().firstOrNull()?.boundsInRoot,
        )
    }

    protected fun ComposeUiTest.stormTile(inputs: Int) {
        openSeries()
        check(tileLook().closeTop != null) { "the tile opens from the reveal" }
        val openTop = checkNotNull(tileLook().closeTop)
        onNodeWithContentDescription(CLOSE).performTouchInput { click() }
        repeat(SETTLE_FRAMES) { frame() }
        val closedPhoto = checkNotNull(tileLook().photo) { "the tile closes on its Close button" }
        onNodeWithContentDescription(PHOTO_TILE).performTouchInput { click() }
        repeat(SETTLE_FRAMES) { frame() }
        check(tileLook().closeTop != null) { "the tile opens on a tap" }
        var expected = true
        val openedBefore = openedItems
        var openTaps = 0
        val media = checkNotNull(screen)
        val kinds = listOf("open tap", "close tap", "back committed", "back cancelled", "back on the open tile")
        val run = chaos(TILE_SEED, inputs, kinds, logSize = 24) {
            val look = tileLook()

            val shown = look.closeTop != null
            val which = random.nextInt(TILE_INPUT_KINDS)
            val pageBacksBefore = pageBacks
            when {
                which <= LAST_OPEN_TAP && look.photo != null -> {
                    played("open tap")
                    if (!expected) openTaps++

                    onRoot().performTouchInput { click(look.photo.center) }
                    expected = true
                    note("open tap at ${look.photo.center}, closeTop ${look.closeTop}")
                }
                which <= LAST_CLOSE_TAP && look.closeTop != null -> {
                    played("close tap")
                    val button = onNodeWithContentDescription(CLOSE).fetchSemanticsNode().boundsInRoot.center
                    onRoot().performTouchInput { click(button) }
                    expected = false
                    note("close tap at $button")
                }
                else -> {
                    val commit = which >= FIRST_BACK_COMMIT
                    played(if (commit) "back committed" else "back cancelled")
                    back(backInput, commit) { phase ->
                        if (phase == BackFixture.Phase.COMPLETED && shown && expected) {
                            frame()
                            assertEquals(pageBacksBefore, pageBacks, "${what()}: a back committed on the open tile went to the page under it")
                            played("back on the open tile")
                        }
                    }
                    if (commit && expected) expected = false
                }
            }
            pause(TILE_MAX_PAUSE_FRAMES)
            note("then Close at ${tileLook().closeTop}, photo ${tileLook().photo}, open model $expected")
            val settled = random.nextInt(TILE_SETTLE_ONE_IN) == 0 &&
                settle({ tileLook() }, { a, b -> a.sameAs(b) }, idle = { !media.flying })
            if (settled) {
                val rest = tileLook()
                if (expected) {
                    assertTrue(
                        rest.closeTop != null && abs(rest.closeTop - openTop) <= TILE_STILL_PX,
                        "${what()}: the last input wants the tile open, it rests with its Close at ${rest.closeTop}, open at $openTop",
                    )
                } else {
                    assertTrue(
                        rest.closeTop == null && rest.photo != null && rest.photo.near(closedPhoto),
                        "${what()}: the last input wants the tile closed, it rests with its Close at ${rest.closeTop} and its photo at ${rest.photo}, closed at $closedPhoto",
                    )
                }
            }
            settled
        }
        mainClock.autoAdvance = true
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(openedBefore + openTaps, openedItems, "a tile opens once for each tap that opens it (seed ${run.seed})")
    }

    private fun Rect.near(other: Rect) = abs(top - other.top) < TILE_STILL_PX && abs(bottom - other.bottom) < TILE_STILL_PX &&
        abs(left - other.left) < TILE_STILL_PX && abs(right - other.right) < TILE_STILL_PX

    private fun Twitch.neverTurnsBack(travel: Float): Boolean {
        if (text.contains("second finger") || text.contains("jerked")) return false
        val legs = LEG.findAll(text).toList()
        val last = legs.lastOrNull() ?: return false
        return legs.all { it.groupValues[1].toInt() * travel <= 0f } && last.groupValues[1].toInt() * travel < 0f && last.groupValues[2].isEmpty()
    }

    private fun ComposeUiTest.bottomControls(): Map<String, Rect> {
        val nodes = onAllNodes(BOTTOM_CONTROLS).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }
        val inFlight = screen?.opened?.none { it.phase.settledOnScreen } ?: true
        if (nodes.isEmpty() || inFlight && nodes.size < BottomTags.size) return emptyMap()
        check(nodes.size == BottomTags.size) { "the bottom controls are ${nodes.size} nodes, not ${BottomTags.size}" }
        val found = nodes.associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }
        return BottomTags.associateWith { found.getValue(it) }
    }

    private fun ComposeUiTest.segments(): Rect? = onAllNodesWithTag(VIEWER_DOTS).fetchSemanticsNodes().singleOrNull { it.layoutInfo.isPlaced }?.boundsInRoot

    private fun ComposeUiTest.assertDotsName(pager: PagerState, what: String) {
        val dots = onAllNodesWithTag(VIEWER_DOTS).fetchSemanticsNodes().singleOrNull { it.layoutInfo.isPlaced } ?: return
        assertEquals("${pager.currentPage + 1} / ${pager.pageCount}", dots.config[SemanticsProperties.StateDescription], what)
    }

    protected fun ComposeUiTest.frame() = mainClock.advanceTimeByFrame()

    private fun ComposeUiTest.pressClose() {
        if (bottomControls().isEmpty()) {
            onRoot().performTouchInput { click(center) }
            repeat(SETTLE_FRAMES) { frame() }
        }
        onNodeWithTag(VIEWER_CLOSE).performTouchInput { click() }
    }

    protected fun ComposeUiTest.reopen() {
        if (phases.lastOrNull() !is ViewerPhase.Open) {
            repeat(SETTLE_FRAMES) { frame() }
            onNodeWithContentDescription(PHOTO_TILE).performTouchInput { click() }
            repeat(SETTLE_FRAMES) { frame() }
        }
        assertTrue(phases.last() is ViewerPhase.Open, "the viewer opens: $phases")
    }

    private class PhotoShot(val top: Int?, val centre: Color)

    private fun ComposeUiTest.photoShot(): PhotoShot {
        val map = onRoot().captureToImage().toPixelMap()
        val x = map.width / 2
        return PhotoShot((0 until map.height).firstOrNull { y -> PhotoColors.any { map[x, y].near(it) } }, map[x, map.height / 2])
    }

    protected fun ComposeUiTest.photoTop(): Int? = photoShot().top

    private fun Color.near(color: Color) = abs(red - color.red) < COLOR_SLACK && abs(green - color.green) < COLOR_SLACK && abs(blue - color.blue) < COLOR_SLACK

    protected var photoSizes = List(PhotoColors.size) { IntSize(PHOTO_WIDTH, PHOTO_HEIGHT) }

    private fun photos() = PhotoColors.mapIndexed { i, color ->
        val id = "photo_$i"
        val size = photoSizes[i]
        val file = File(dir, "$id-${size.width}x${size.height}.jpg").apply {
            Surface.makeRasterN32Premul(size.width, size.height).use { surface ->
                surface.canvas.clear(color.toArgb())
                writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
            }
        }
        photoOf(id, start + 1.hours, start - (PhotoColors.size - i).hours / 60).copy(width = size.width, height = size.height).toShot(file.path)
    }

    protected var pillOpen by mutableStateOf(false)

    protected fun pressBack() = backInput.back()

    protected fun ComposeUiTest.openPill(open: Boolean = true) {
        if (screen == null) {
            val items = photos()
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                    DisposableEffect(dispatcher) {
                        dispatcher.addInput(backInput)
                        onDispose { dispatcher.removeInput(backInput) }
                    }
                    TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(), LocalHaptics provides haptics) {
                        MaterialTheme(lightColorScheme(primary = Color.Black)) {
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                                WithFullScreen(true) {
                                    LocalMediaScreen.current?.let { media ->
                                        screen = media
                                        LaunchedEffect(media) {
                                            launch { snapshotFlow { media.opened.firstOrNull() }.collect { it?.let(::watch) } }
                                            snapshotFlow { media.opened.firstOrNull()?.phase }.collect {
                                                if (it != null &&
                                                    it != phases.lastOrNull()
                                                ) {
                                                    phases += it
                                                }
                                            }
                                        }
                                    }
                                    with(LocalDensity.current) {
                                        Box(
                                            Modifier.offset(
                                                PILL.left.toDp(),
                                                PILL.top.toDp(),
                                            ).size(PILL.width.toDp(), PILL.height.toDp()).background(PhotoColors[0]),
                                        )
                                    }
                                    if (pillOpen) {
                                        HostedViewer(TileSeries(items, emptySet(), onShare = {}), 0, PILL, {}, {
                                            pillOpen =
                                                false
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        pillOpen = open
    }

    protected fun ComposeUiTest.openSeries() {
        val items = photos()
        val state = elements { photo(items.last().photo) }
        val series = TileSeries(items, emptySet(), onShare = {}, onOpened = { openedItems++ })
        val reveal = mutableStateOf<Revealing?>(null)
        reveal.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { reveal.value = null })
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                touchSlop = LocalViewConfiguration.current.touchSlop
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(backInput)
                    onDispose { dispatcher.removeInput(backInput) }
                }
                BackHandler { pageBacks++ }
                TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(), LocalHaptics provides haptics) {
                    MaterialTheme(lightColorScheme(primary = Color.Black)) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            WithFullScreen(true) {
                                LocalMediaScreen.current?.let { media ->
                                    screen = media
                                    LaunchedEffect(media) {
                                        launch { snapshotFlow { media.opened.firstOrNull() }.collect { it?.let(::watch) } }
                                        snapshotFlow { media.opened.firstOrNull()?.phase }.collect { if (it != null && it != phases.lastOrNull()) phases += it }
                                    }
                                }
                                CardGrid(Tiles.views(state), GridKind.DETAIL, items.last().file, null, reveal = reveal.value, series = series)
                            }
                        }
                    }
                }
            }
        }
        repeat(SETTLE_FRAMES) { frame() }
    }

    protected companion object {
        val BottomTags = listOf(VIEWER_SHARE, VIEWER_CLOSE)
        val BOTTOM_CONTROLS = BottomTags.map { hasTestTag(it) }.reduce { a, b -> a or b }
        val PILL = Rect(40f, 60f, 120f, 120f)
        const val SEED = 20261118
        const val TOUCHES = 150
        const val TILE_SEED = 20261124
        const val FLIGHT_SEED = 20261213
        const val FLIGHT_TOUCHES = 60
        const val OPEN_FLIGHT_FRAMES = 14
        const val TILE_INPUTS = 150
        const val TILE_INPUT_KINDS = 6
        const val LAST_OPEN_TAP = 1
        const val LAST_CLOSE_TAP = 2
        const val FIRST_BACK_COMMIT = 4
        const val TILE_MAX_PAUSE_FRAMES = 30
        const val TILE_SETTLE_ONE_IN = 3
        const val TILE_STILL_PX = 0.05f
        const val REACH = 0.9f
        const val MAX_WAIT_FRAMES = 45
        const val MIN_LANDINGS = 1
        const val ZOOM_OUT_EVERY = 5
        const val SETTLE_FRAMES = 60
        const val REST_SLACK_PX = 2
        const val PULL_STEPS = 12
        const val PAST_REACH = 160f
        const val SHORT_PULL = 40f
        const val COMMITS = 0.18f
        const val COMMIT_SLACK = 0.02f
        val LEG = Regex("""\((-?\d+), -?\d+\) in \d+ ms(, held \d+ ms)?""")
        const val COLOR_SLACK = 0.06f
        const val PHOTO_WIDTH = 400
        const val PHOTO_HEIGHT = 300
        const val FULL_SCREEN = "Full screen"
        const val EXIT_FULL_SCREEN = "Exit full screen"
        const val CLOSE = "Close"
        const val PHOTO_TILE = "Photo"
        val PhotoColors = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835))
        val Tiles = listOf(
            tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)),
        )
    }
}

internal fun viewerEdgeEvents(phase: ViewerPhase): List<ViewerEvent> {
    val page = when (phase) {
        ViewerPhase.Closed -> null
        is ViewerPhase.Opening -> phase.page
        is ViewerPhase.Open -> phase.page
        is ViewerPhase.Paging -> phase.to
        is ViewerPhase.Closing -> phase.page
    }
    val paged = page?.let { listOf(ViewerEvent.OpenAsked(it), ViewerEvent.PageMoving(it), ViewerEvent.PageSettled(it)) }.orEmpty()
    return paged + listOf(ViewerEvent.CloseAsked(true), ViewerEvent.CloseAsked(false), ViewerEvent.Landed)
}
