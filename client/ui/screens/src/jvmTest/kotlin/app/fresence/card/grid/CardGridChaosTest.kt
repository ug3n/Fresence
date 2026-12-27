@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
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
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.viewerEdgeEvents
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PhoneWindow
import app.fresence.card.tile.Revealing
import app.fresence.card.tile.TileEvent
import app.fresence.card.tile.TileOpenState
import app.fresence.card.tile.TilePhase
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WithFullScreen
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.kind
import app.fresence.card.tile.on
import app.fresence.card.tile.photoOf
import app.fresence.card.tile.providesWithMedia
import app.fresence.card.tile.rows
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
import app.fresence.ui.app.back
import app.fresence.ui.editor.height
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.BackHandler
import app.fresence.uikit.PhaseLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.chaos
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.random.nextInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class CardGridChaosTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val backInput = TestBack()
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }
    private val row = mutableStateOf<Revealing?>(null)
    private val detail = mutableStateOf<Revealing?>(null)
    private val cards = CardAmbient()
    private val phases = mutableMapOf(GridKind.ROW to TilePhase.Closed as TilePhase, GridKind.DETAIL to TilePhase.Closed as TilePhase)
    private val moves = mapOf(
        GridKind.ROW to PhaseLog<TilePhase, TileEvent>(TilePhase::on) { touchText },
        GridKind.DETAIL to PhaseLog<TilePhase, TileEvent>(TilePhase::on) { touchText },
    )
    private var touchText = "the setup"
    private var screen: MediaScreen? = null
    private lateinit var series: TileSeries
    private var cardBacks = 0
    private val viewerMoves = mutableListOf<String>()
    private val viewerLog = PhaseLog<ViewerPhase, ViewerEvent>(ViewerPhase::on) { touchText }
    private val watchedViewers = mutableSetOf<MediaViewerState>()
    private var fullScreenAtOnce = 0
    private var revealsAsked = 0
    private var revealsDone = 0
    private lateinit var dir: File

    @BeforeTest
    fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "card-grid-chaos-${ProcessHandle.current().pid()}").apply { mkdirs() }
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .build()
        }
    }

    @AfterTest
    fun tearDown() {
        viewerLog.close()
        moves.values.forEach { it.close() }
        SingletonImageLoader.reset()
    }

    @Test
    fun twitchyTapsRevealsAndBacksLeaveEachGridInOnePhaseTheScreenAgreesWith() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoComposeUiTest(PhoneWindow, testTimeout = twitchyTimeout(touches * SLOW_FACTOR)) { storm(touches) }
    }

    @Test
    fun aTileOpenAndCloseLandWithinThreeFramesWithTheScaleAtZero() = runSkikoComposeUiTest(PhoneWindow, effectContext = NoMotion) {
        openTwoGrids()
        val media = checkNotNull(screen)
        val failures = mutableListOf<String>()
        fun leg(kind: GridKind, leg: String, opening: Boolean, tilePoint: Offset, shownBy: Int, landedBy: Int) {
            val frames = (1..WATCHED_FRAMES).map { frame ->
                frame()
                val up = media.opened.any { it.phase.fullScreen }
                val hosts = onAllNodesWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNodes()
                val pixels = onRoot().captureToImage().toPixelMap()
                val center = Offset(pixels.width / 2f, pixels.height / 2f)
                fun red(at: Offset): Boolean = pixels[at.x.toInt(), at.y.toInt()].let { it.red > 0.8f && it.green < 0.4f && it.blue < 0.4f }
                val fullPicture = red(center)
                val tiles = GridKind.entries.associateWith { tilesIn(it) }
                val shown = if (opening) {
                    fullPicture && hosts.singleOrNull()?.boundsInRoot?.contains(center) == true
                } else {
                    !fullPicture && red(tilePoint) &&
                        hosts.isEmpty()
                }
                val landed = shown && !media.flying && up == opening && if (opening) {
                    media.opened.singleOrNull()?.let { it.phase == ViewerPhase.Open(0) && it.screenPager?.settledPage == 0 } == true &&
                        phases.getValue(kind) == TilePhase.Viewing("i0", series.items.first().id) && tiles.getValue(kind) == 0
                } else {
                    media.opened.isEmpty() && phases.values.all { it == TilePhase.Closed } && tiles.values.all { it == 1 }
                }
                Triple(
                    shown,
                    landed,
                    "frame $frame: viewers=${media.opened.map {
                        it.phase
                    }}, flight=${media.flying}, overlay=$up, hosts=${hosts.size}, fullPicture=$fullPicture, phases=$phases",
                )
            }
            val firstShown = frames.indexOfFirst { it.first } + 1
            val firstLanded = frames.indexOfFirst { it.second } + 1
            val bounced = firstLanded > 0 && frames.drop(firstLanded).any { !it.second }
            if (firstShown !in 1..shownBy || firstLanded !in 1..landedBy || bounced) {
                failures +=
                    "$kind $leg: shown on frame $firstShown (at most $shownBy), landed on $firstLanded (at most $landedBy), bounced=$bounced\n  " +
                    frames.joinToString("\n  ") { it.third }
            }
        }
        for (kind in GridKind.entries) {
            for (close in listOf("Close", "back")) {
                val tile = tileCenter(kind)
                onRoot().performTouchInput { click(tile) }
                leg(kind, "tap before $close", opening = true, tile, shownBy = OPEN_FRAMES, landedBy = OPEN_FRAMES)
                if (close == "Close") onNodeWithContentDescription(CLOSE).performTouchInput { click() } else backInput.back()
                leg(kind, close, opening = false, tile, shownBy = CLOSE_SHOWN_FRAMES, landedBy = CLOSE_FRAMES)
            }
        }
        assertEquals(0, cardBacks, "a back on a viewed grid went to the card")
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun ComposeUiTest.storm(touches: Int) {
        openTwoGrids()
        val media = checkNotNull(screen)
        val heights = GridKind.entries.associateWith { gridBounds(it).height }
        var serial = 0
        var rests = 0
        val kinds =
            listOf(
                "tap on the row tile",
                "tap on the detail tile",
                "tap on close",
                "back committed",
                "back cancelled",
                "reveal with an item",
                "reveal without an item",
                "back on the viewed grid",
            )
        val run = chaos(SEED, touches, kinds, logSize = LOG_SIZE) {
            val which = random.nextInt(0 until kinds.size - 1)
            when (which) {
                0, 1 -> {
                    val kind = GridKind.entries[which]
                    val at = tileCenter(kind)
                    played(kinds[which])
                    touchText = "touch $touch of seed $seed, tap on the ${kind.name.lowercase()} grid"
                    onRoot().performTouchInput { click(at) }
                    note("tap at $at")
                }
                2 -> {
                    played("tap on close")
                    touchText = "touch $touch of seed $seed, tap on close"
                    val close = onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().firstOrNull()
                    if (close != null) onRoot().performTouchInput { click(close.boundsInRoot.center) }
                    note("tap on close at ${close?.boundsInRoot?.center}")
                }
                3, 4 -> {
                    val commit = which == 3
                    played(kinds[which])
                    touchText = "touch $touch of seed $seed, back ${if (commit) "committed" else "cancelled"}"
                    val viewedAtStart = phases.values.any { it is TilePhase.Viewing }
                    var viewedThroughout = viewedAtStart
                    val backsBefore = cardBacks
                    back(backInput, commit, each = { viewedThroughout = viewedThroughout && phases.values.any { it is TilePhase.Viewing } }) { phase ->
                        if (phase == BackFixture.Phase.COMPLETED && viewedThroughout) {
                            played("back on the viewed grid")
                            assertEquals(backsBefore, cardBacks, "${what()}: a back committed on a viewed grid went to the card under it")
                        }
                    }
                }
                else -> {
                    val kind = if (which == 5) GridKind.ROW else GridKind.DETAIL
                    val state = if (kind == GridKind.ROW) row else detail
                    val withItem = random.nextBoolean()
                    played(if (withItem) "reveal with an item" else "reveal without an item")
                    touchText = "touch $touch of seed $seed, reveal ${if (withItem) "with an item" else "without an item"} on the ${kind.name.lowercase()} grid"
                    revealsAsked++
                    serial++
                    val item = if (withItem) "photo_${random.nextInt(0 until PhotoColors.size)}" else null
                    state.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = {
                        revealsDone++
                        state.value = null
                    }, serial = serial, item = item)
                    note("reveal $serial of $item on $kind")
                }
            }
            pause(MAX_PAUSE_FRAMES) { assertOneFullScreen() }
            val settled = random.nextInt(SETTLE_ONE_IN) == 0 &&
                settle({ phases.values.toList() to media.opened.map { it.phase } }, idle = {
                    !media.flying &&
                        media.opened.none { it.zoom.running || it.zoom.zoomed }
                }, each = { assertOneFullScreen() })
            if (settled) {
                assertAtRest(media, heights, what())
                rests++
            }
            settled
        }
        repeat(SETTLE_FRAMES) { frame() }
        assertEquals(revealsAsked, revealsDone, "a reveal never finished (seed ${run.seed})")
        while (phases.values.any { it is TilePhase.Viewing }) {
            onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().firstOrNull()?.let { close ->
                onRoot().performTouchInput { click(close.boundsInRoot.center) }
            }
            repeat(SETTLE_FRAMES) { frame() }
            if (phases.values.any { it is TilePhase.Viewing } && onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().isEmpty()) break
        }
        touchText = "the final rest"
        assertAtRest(media, heights, "the final rest of seed ${run.seed}")
        assertTrue(fullScreenAtOnce == 1, "the run never held a full screen viewer: $fullScreenAtOnce")
        assertTrue(rests >= touches / MIN_REST_ONE_IN, "only $rests of $touches touches came to rest (seed ${run.seed})")
    }

    private fun ComposeUiTest.assertOneFullScreen() {
        val full = checkNotNull(screen).opened.count { it.phase.showing }
        fullScreenAtOnce = maxOf(fullScreenAtOnce, full)
        assertTrue(full <= 1, "$touchText: $full viewers of one screen were open or opening in one frame")
    }

    private fun ComposeUiTest.assertAtRest(media: MediaScreen, heights: Map<GridKind, Float>, what: String) {
        waitForIdle()
        moves.values.forEach { log -> log.check { null } }
        val viewing = phases.filterValues { it is TilePhase.Viewing }
        assertTrue(
            viewing.size <= 1,
            "$what: two grids rest viewing: $phases, viewers ${media.opened.map {
                it.phase
            }}, viewer moves ${viewerMoves.takeLast(14)}, last moves ${moves.mapValues { (_, log) ->
                log.entries.takeLast(4).map { "${it.touch}: ${it.event}" }
            }}",
        )
        assertEquals(
            viewing.size,
            media.opened.count {
                it.phase.fullScreen
            },
            "$what: ${viewing.size} grids are viewing, the screen has ${media.opened.map { it.phase }}",
        )
        assertEquals(viewing.size, media.opened.size, "$what: a viewer is composed beside the phases $phases: ${media.opened.map { it.phase }}")
        (viewing.values.singleOrNull() as? TilePhase.Viewing)?.let { open ->
            assertEquals(
                series.items.indexOfFirst {
                    it.id == open.item
                },
                media.opened.single().screenPager?.settledPage,
                "$what: the viewer shows another page than the phase $open",
            )
        }
        GridKind.entries.forEach { kind -> assertEquals(heights.getValue(kind), gridBounds(kind).height, "$what: the ${kind.name.lowercase()} grid moved") }
        GridKind.entries.forEach { kind ->
            val covered = phases.getValue(kind) is TilePhase.Viewing
            assertEquals(
                if (covered) 0 else 1,
                tilesIn(kind),
                "$what: the ${kind.name.lowercase()} tile is ${if (covered) "drawn under" else "hidden after"} its viewer, phase ${phases.getValue(kind)}",
            )
        }
    }

    private fun ComposeUiTest.gridBounds(kind: GridKind): Rect =
        onNodeWithTag(if (kind == GridKind.ROW) ROW_GRID else DETAIL_GRID).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.tileCenter(kind: GridKind): Offset {
        val grid = gridBounds(kind)
        return onAllNodesWithContentDescription(PHOTO_TILE).fetchSemanticsNodes().map { it.boundsInRoot.center }.firstOrNull { grid.contains(it) }
            ?: grid.center
    }

    private fun ComposeUiTest.tilesIn(kind: GridKind): Int {
        val grid = gridBounds(kind)
        return onAllNodesWithContentDescription(PHOTO_TILE).fetchSemanticsNodes().count { grid.contains(it.boundsInRoot.center) }
    }

    private fun ComposeUiTest.frame() = mainClock.advanceTimeByFrame()

    private fun photos() = PhotoColors.mapIndexed { i, color ->
        val id = "photo_$i"
        val file = File(dir, "$id.jpg").apply {
            Surface.makeRasterN32Premul(PHOTO_WIDTH, PHOTO_HEIGHT).use { surface ->
                surface.canvas.clear(color.toArgb())
                writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
            }
        }
        photoOf(id, start + 1.hours, start - (PhotoColors.size - i).hours / 60).toShot(file.path)
    }

    private fun ComposeUiTest.openTwoGrids() {
        val items = photos()
        val state = elements { photo(items.last().photo) }
        series = TileSeries(items, emptySet(), onShare = {})
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
                DisposableEffect(dispatcher) {
                    dispatcher.addInput(backInput)
                    onDispose { dispatcher.removeInput(backInput) }
                }
                BackHandler { cardBacks++ }
                TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme(lightColorScheme(primary = Color.Black)) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            WithFullScreen(true) {
                                LocalMediaScreen.current?.let { media ->
                                    screen = media
                                    LaunchedEffect(media) {
                                        snapshotFlow { media.opened.count { it.phase.showing } }.collect {
                                            fullScreenAtOnce =
                                                maxOf(fullScreenAtOnce, it)
                                        }
                                    }
                                    LaunchedEffect(media) {
                                        snapshotFlow { media.opened.toList() }.collect { viewers ->
                                            viewers.filter { watchedViewers.add(it) }.forEach { v ->
                                                val name = System.identityHashCode(v) % 1000
                                                viewerLog.watch({ v.phase }, ::viewerEdgeEvents) { entry ->
                                                    viewerMoves += "${touchText.take(40)} $name: ${entry.event} ${entry.old}->${entry.new}"
                                                }
                                            }
                                        }
                                    }
                                }
                                Column {
                                    CardGrid(
                                        RowTile.views(state),
                                        GridKind.ROW,
                                        items.last().file,
                                        null,
                                        Modifier.testTag(ROW_GRID),
                                        reveal = row.value,
                                        series = series,
                                        opening = watchedOpening(GridKind.ROW),
                                    )
                                    CardGrid(
                                        DetailTile.views(state),
                                        GridKind.DETAIL,
                                        items.last().file,
                                        null,
                                        Modifier.testTag(DETAIL_GRID),
                                        reveal = detail.value,
                                        series = series,
                                        opening = watchedOpening(GridKind.DETAIL),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        repeat(SETTLE_FRAMES) { frame() }
    }

    @Composable
    private fun watchedOpening(kind: GridKind): TileOpenState {
        val opening = rememberTileOpenState(kind)
        LaunchedEffect(opening) { moves.getValue(kind).watch({ opening.phase }, ::tileEdgeEvents) { phases[kind] = it.new } }
        return opening
    }

    private fun tileEdgeEvents(phase: TilePhase): List<TileEvent> = when (phase) {
        TilePhase.Closed -> listOf(TileEvent.ViewerClosed, TileEvent.TileGone)
        is TilePhase.Viewing -> listOf(
            TileEvent.Tap(phase.tile, phase.item),
            TileEvent.ItemShown(phase.item),
            TileEvent.Reveal(phase.tile, phase.item),
        )
    }

    private companion object {
        const val SEED = 20261207
        const val TOUCHES = 100
        const val SLOW_FACTOR = 6
        const val LOG_SIZE = 24
        const val MAX_PAUSE_FRAMES = 30
        const val SETTLE_ONE_IN = 3
        const val MIN_REST_ONE_IN = 10
        const val SETTLE_FRAMES = 60

        // TODO: 1 frame each once MediaScreenLayout reads the viewer phase in the pass that sets it, not a composition later.
        const val OPEN_FRAMES = 3
        const val CLOSE_SHOWN_FRAMES = 2
        const val CLOSE_FRAMES = 3
        const val WATCHED_FRAMES = 8
        const val PHOTO_WIDTH = 400
        const val PHOTO_HEIGHT = 300
        const val CLOSE = "Close"
        const val PHOTO_TILE = "Photo"
        const val ROW_GRID = "row_grid"
        const val DETAIL_GRID = "detail_grid"
        val PhotoColors = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835))
        val RowTile = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 1)))
        val DetailTile = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)))
    }
}
