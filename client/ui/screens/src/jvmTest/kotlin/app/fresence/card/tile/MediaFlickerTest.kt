@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CARD_RESIZE_MS
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.LocalDrawnAlpha
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.PLAYBACK_EDGE_TAG
import app.fresence.card.media.PLAYBACK_RIM_TAG
import app.fresence.card.media.Registers
import app.fresence.card.media.ScreenBackdrop
import app.fresence.card.media.ScreenCorner
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.capturedWithoutStrip
import app.fresence.card.media.headerShade
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.media.withoutHeaderShade
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.ViewerPhase
import app.fresence.ui.app.FrameSlowDecoder
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.showsDescription
import app.fresence.ui.editor.moved
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.room.composedFrames
import app.fresence.ui.rooms.FRESH_PILL_TAG
import app.fresence.ui.rooms.FRESH_THUMB_TAG
import app.fresence.ui.rooms.FreshPill
import app.fresence.ui.rooms.MediaFiles
import app.fresence.ui.rooms.PersonCard
import app.fresence.ui.rooms.ThumbRing
import app.fresence.ui.rooms.ThumbSize
import app.fresence.ui.rooms.pillStack
import app.fresence.ui.rooms.roomUi
import app.fresence.uikit.BackHandler
import app.fresence.uikit.ColorMatch
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MotionLog
import app.fresence.uikit.boundsOf
import app.fresence.uikit.captureToImage
import app.fresence.uikit.channelDistance
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.FlightStage
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.theme.MediaShade
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
abstract class MediaFlickerRig {
    internal val start = Instant.parse("2026-10-01T12:00:00Z")
    internal val frames = MutableStateFlow(0L)
    internal val rims = StageRims()
    internal val viewed = mutableListOf<String>()
    internal val phases = mutableListOf<ViewerPhase>()
    internal val buzzes = mutableListOf<HapticFeedbackType>()
    internal val roomShown = mutableStateOf(true)
    internal val tilesShown = mutableStateOf(true)
    internal val regridAt = mutableStateOf<Instant?>(null)
    internal val haptics = Haptics(
        null,
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                buzzes += hapticFeedbackType
            }
        },
    )
    internal var cards = CardAmbient()
    internal var media: MediaScreen? = null
    internal var gridHeight = 0
    internal val back = TestBack()
    internal var cardBacks = 0
    internal lateinit var dir: File

    @BeforeTest
    fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "media-flicker-${ProcessHandle.current().pid()}").apply { mkdirs() }
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .components { add(FrameSlowDecoder.Factory(frames, DECODE_FRAMES)) }
                .build()
        }
    }

    @AfterTest
    fun tearDown() {
        SingletonImageLoader.reset()
    }

    internal class Landing(val flight: PixelMap, val rest: PixelMap) {
        fun changedIn(area: IntRect, slack: Float = COLOR_SLACK) =
            (area.left until area.right).sumOf { x -> (area.top until area.bottom).count { y -> !flight[x, y].near(rest[x, y], slack) } }

        private fun Color.near(color: Color, slack: Float) = abs(red - color.red) < slack && abs(green - color.green) < slack && abs(blue - color.blue) < slack
    }

    internal fun ComposeUiTest.lastFlightFrameAndTile(drawnAlpha: Float, expiresIn: Duration = 1.hours): Pair<IntRect, Landing> {
        openSeries(photos(expiresIn), WidgetKind.PHOTOS, opened = false, drawnAlpha = drawnAlpha)
        val tile = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().first().boundsInRoot.roundToIntRect()
        openViewer()
        settle()
        onNodeWithContentDescription(CLOSE).tap()
        var lastFlight: ImageBitmap? = null
        var firstRest: ImageBitmap? = null
        repeat(RECORDED_FRAMES + LANDING_FRAMES) {
            frame()
            if (viewerUp() || media?.flying == true) {
                lastFlight = onRoot().captureToImage()
            } else if (lastFlight != null && firstRest == null) {
                firstRest = onRoot().captureToImage()
            }
        }
        val flight = assertNotNull(lastFlight, "the viewer never flew back")
        val rest = assertNotNull(firstRest, "the flight never landed")
        if (expiresIn == 23.hours) saveStrip("faded-expiry-landing", listOf(flight, rest), Glitch(GlitchKind.FLASH, 0, 1, 0, Offset.Zero))
        return tile to Landing(flight.toPixelMap(), rest.toPixelMap())
    }

    internal fun FrameTrace.glyphInk() = bounds.getValue(CLIP_GLYPH_TAG).mapIndexed { frame, disc ->
        disc?.center?.let { tinting(frame, it - Offset(GLYPH_STROKE_PX, 0f), it - Offset(GLYPH_OUTSIDE_PX, 0f)) } ?: 0f
    }

    internal fun FrameTrace.rimInk() = bounds.getValue(PLAYBACK_RIM_TAG).mapIndexed { frame, rim ->
        rim?.let { Offset(it.left + RIM_FROM_EDGE_PX, it.center.y) }?.let { lightening(frame, it, it + Offset(RIM_REFERENCE_PX, 0f)) } ?: 0f
    }

    internal fun FrameTrace.edgeInk() = bounds.getValue(PLAYBACK_EDGE_TAG).mapIndexed { frame, edge ->
        edge?.let { Offset(it.right - LINE_FROM_END_PX, it.center.y) }?.let { lightening(frame, it, it - Offset(0f, LINE_REFERENCE_PX)) } ?: 0f
    }

    internal fun FrameTrace.pixel(frame: Int, at: Offset) = images[frame][at.x.toInt().coerceIn(0, size.first - 1), at.y.toInt().coerceIn(0, size.second - 1)]

    internal fun FrameTrace.tinting(frame: Int, at: Offset, beside: Offset): Float {
        val on = pixel(frame, at)
        val off = pixel(frame, beside)
        return maxOf(abs(on.red - off.red), abs(on.green - off.green), abs(on.blue - off.blue))
    }

    internal fun FrameTrace.lightening(frame: Int, at: Offset, beside: Offset): Float {
        val on = pixel(frame, at)
        val off = pixel(frame, beside)
        val (a, b) = listOf(on.red to off.red, on.green to off.green, on.blue to off.blue).minBy { it.second }
        return if (b > 1f - MIN_BACKDROP) 0f else (a - b) / (1f - b)
    }

    internal class SwipedFrame(val flying: Boolean, val travel: Float, val photo: IntRect?, val neighbour: IntRect?)

    internal fun ComposeUiTest.openFlightSwiped(
        open: MutableState<Boolean>,
        swipe: Boolean,
        frames: Int = SWIPED_FLIGHT_FRAMES,
        movingFrames: Int = SWIPED_FLIGHT_FRAMES,
        stepDp: Dp = SIDE_SWIPE_STEP,
        flings: Boolean = false,
    ): Pair<Float, List<SwipedFrame>> {
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        open.value = true
        repeat(MID_FLIGHT_FRAMES) { frame() }
        var slop = 0f
        var step = 0f
        var start = Offset.Zero
        onRoot().performTouchInput {
            slop = viewConfiguration.touchSlop
            step = stepDp.toPx()
            start = center
            if (swipe) down(center)
        }
        var lifted = false
        val seen = (1..frames).map { i ->
            val travel = step * minOf(i, movingFrames)
            if (swipe && i <= movingFrames) onRoot().performTouchInput { moveTo(start - Offset(travel, 0f), delayMillis = 0L) }
            if (swipe && flings && i == movingFrames) {
                onRoot().performTouchInput { up() }
                lifted = true
            }
            frame()
            val map = capturedWithoutStrip()
            SwipedFrame(media?.flying == true, if (swipe) travel else 0f, map.boxOf(PhotoColors[0]), map.boxOf(PhotoColors[1]))
        }
        if (swipe && !lifted) onRoot().performTouchInput { up() }
        settle()
        return slop to seen
    }

    internal fun PixelMap.boxOf(color: Color): IntRect? {
        val match = ColorMatch(listOf(color), COLOR_SLACK)
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (y in 0 until height step 2) {
            for (x in 0 until width) {
                if (match.at(this, x, y) == 0L) continue
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x + 1)
                bottom = maxOf(bottom, y + 1)
            }
        }
        return if (left > right) null else IntRect(left, top, right, bottom)
    }

    internal fun ComposeUiTest.firstPhotoRight(): Int? {
        val map = onRoot().captureToImage().toPixelMap()
        val y = map.height / 2
        return (0 until map.width).lastOrNull { x -> map[x, y].near(PhotoColors[0]) }?.plus(1)
    }

    internal fun ComposeUiTest.openTileless(items: List<SeriesItem>, open: MutableState<Boolean>) {
        mainClock.autoAdvance = false
        setContent {
            val series = remember { TileSeries(items, emptySet()) }
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        if (open.value) {
                            HostedViewer(series, 0, Rect(PILL_AT, PILL_AT, PILL_AT + PILL_SIDE, PILL_AT + PILL_SIDE), {}, {
                                open.value =
                                    false
                            })
                        }
                    }
                }
            }
        }
    }

    internal fun ComposeUiTest.openTileless(items: List<SeriesItem>) {
        mainClock.autoAdvance = false
        setContent {
            val series = remember { TileSeries(items, emptySet()) }
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme { WithFullScreen(true) { HostedViewer(series, 0, Rect(0f, 0f, 100f, 100f), {}, {}) } }
            }
        }
    }

    internal fun ComposeUiTest.cornerShare(fullWidth: Int): Float? {
        val map = onRoot().captureToImage().toPixelMap()
        val corner = listOf(QuadrantColors[0], still(QuadrantColors[0]))
        val frame = map.boundsOf(QuadrantColors + QuadrantColors.map(::still)) ?: return null
        if (frame.width < fullWidth - 1) return null
        val y = frame.top + frame.height / 4
        val edge = (frame.left until frame.right).firstOrNull { x -> corner.none { map[x, y].near(it) } } ?: frame.right
        return (edge - frame.left).toFloat() / frame.width
    }

    // Its corner grows as it plays, so a frame from earlier in the clip has a smaller one.
    internal fun growingCornerClip(endsAfter: Int? = null): SeriesItem {
        val (corner, rest) = QuadrantColors
        cards = CardAmbient(
            FakeClipDecoder(
                still = { quadrant(still(corner), still(rest), GROWING_CORNER_FROM) },
                mutedShows = true,
                playing = { _, from, show ->
                    val shownFrom = frames.value + DECODE_FRAMES
                    val skipped = ((from ?: Duration.ZERO) / FRAME).toInt()
                    val length = endsAfter?.let { FRAME * it } ?: 30.seconds
                    frames.first { frame ->
                        val played = (frame - shownFrom).toInt() + skipped
                        if (frame >=
                            shownFrom
                        ) {
                            show(
                                quadrant(corner, rest, (GROWING_CORNER_FROM + played * GROWING_CORNER_STEP).coerceAtMost(GROWING_CORNER_TO)),
                                FRAME * played,
                                length,
                            )
                        }
                        endsAfter != null && played >= endsAfter
                    }
                },
            ),
        )
        return clipOf("clip_q", start + 1.hours, start - 1.hours / 120).toReel("clip_q.mp4")
    }

    internal fun quadrant(corner: Color, rest: Color, share: Float, side: Int = 64) = ImageBitmap(side, side).apply {
        val canvas = Canvas(this)
        canvas.drawRect(0f, 0f, side.toFloat(), side.toFloat(), Paint().apply { color = rest })
        canvas.drawRect(0f, 0f, side * share, side * share, Paint().apply { color = corner })
    }

    internal fun PixelMap.meanX(color: Color): Float? {
        val match = ColorMatch(listOf(color), COLOR_SLACK)
        var sum = 0L
        var found = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (match.at(this, x, y) != 0L) {
                    sum += x
                    found++
                }
            }
        }
        return if (found < MIN_SEEN_PIXELS) null else sum.toFloat() / found
    }

    internal fun ComposeUiTest.cornersAfter(button: String): List<MediaCorner?> {
        val before = mediaCorner()
        if (button == FULL_SCREEN) openViewer() else onNodeWithContentDescription(CLOSE).tap()
        return listOf(before) + List(CARD_RESIZE_MS / FRAME_MS + LANDED_FRAMES) {
            frame()
            mediaCorner()
        }
    }

    internal fun ComposeUiTest.mediaCorner(): MediaCorner? = capturedWithoutStrip().mediaCorner(with(density) { CORNER_BOX.roundToPx() })

    internal fun PixelMap.backdropStrip(bounds: IntRect, box: Int): List<Color> {
        val above = bounds.top - 1
        val beside = bounds.left - 1
        val alongTop = if (above < 0) emptyList() else (bounds.left + box until minOf(bounds.left + 2 * box, bounds.right)).map { this[it, above] }
        val alongLeft = if (beside < 0) emptyList() else (bounds.top + box until minOf(bounds.top + 2 * box, bounds.bottom)).map { this[beside, it] }
        return alongTop + alongLeft
    }

    internal fun PixelMap.mediaCorner(boxPx: Int): MediaCorner? {
        val bounds = boundsOf(PhotoColors) ?: return null
        val box = minOf(bounds.width / 2, bounds.height / 2, boxPx)
        val photo = this[bounds.center.x, bounds.center.y]
        val strip = backdropStrip(bounds, box)
        if (strip.isEmpty()) return if (this[bounds.left, bounds.top].distanceTo(photo) < CORNER_SQUARE_DISTANCE) MediaCorner(bounds, 0f) else null
        val backdrop = strip.first()
        if (strip.any { it.distanceTo(backdrop) > MAX_BACKDROP_SPREAD }) return null
        if (backdrop.distanceTo(photo) < CORNER_SQUARE_DISTANCE) return null
        val left = (bounds.left - 1).coerceAtLeast(0)
        val top = (bounds.top - 1).coerceAtLeast(0)
        fun coverage(x: Int, y: Int) = (1f - this[x, y].distanceTo(photo) / backdrop.distanceTo(photo)).coerceIn(0f, 1f)
        val leftEdge = (left until left + box).sumOf { 1.0 - coverage(it, bounds.center.y) }.toFloat()
        val topEdge = (top until top + box).sumOf { 1.0 - coverage(bounds.center.x, it) }.toFloat()
        var uncovered = 0f
        for (x in left until left + box) for (y in top until top + box) uncovered += 1f - coverage(x, y)
        val cut = uncovered - box * leftEdge - box * topEdge + leftEdge * topEdge
        return MediaCorner(bounds, sqrt(cut.coerceAtLeast(0f) / (1f - PI.toFloat() / 4)))
    }

    internal fun Color.distanceTo(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue)

    internal class MediaCorner(val bounds: IntRect, val radius: Float) {
        override fun toString() = "${bounds.width}x${bounds.height} r=${"%.1f".format(radius)}px"
    }

    internal fun List<MediaCorner?>.cornerMoves(name: String, startPx: Float, endPx: Float): List<String> {
        val shown = filterNotNull()
        if (shown.isEmpty()) return listOf("$name: no frame gave a corner, the backdrop was never uniform around the photo")
        val from = shown.first()
        val to = shown.last()
        if (abs(to.bounds.width - from.bounds.width) < 1) return listOf("$name: the photo did not fly from $from to $to")
        val faults = mutableListOf<String>()
        if (abs(from.radius - startPx) > CORNER_SLACK_PX) faults += "$name: starts at $from, not at ${startPx}px"
        if (abs(to.radius - endPx) > CORNER_SLACK_PX) faults += "$name: lands at $to, not at ${endPx}px"
        zipWithNext().forEachIndexed { at, (a, b) ->
            if (a == null || b == null) return@forEachIndexed
            val move = (b.radius - a.radius) * (endPx - startPx).sign
            if (move < -CORNER_SLACK_PX) faults += "$name: the corner went back from $a to $b on frame $at"
            if (abs(b.radius - a.radius) > CORNER_STEP_PX) faults += "$name: the corner stepped from $a to $b on frame $at"
        }
        return faults
    }

    internal fun IntRect.near(rect: Rect) = listOf(left - rect.left, top - rect.top, right - rect.right, bottom - rect.bottom).all { abs(it) <= CROP_SLACK_PX }

    internal fun ComposeUiTest.assertMediaFillsItsFlyingFrame(items: List<SeriesItem>, opens: WidgetKind, cardWidth: Dp? = LANDSCAPE_CARD) {
        openSeries(items, opens, opened = false, cardWidth = cardWidth)
        val entering = flightAfter(FULL_SCREEN)
        val leaving = flightAfter(EXIT_FULL_SCREEN)
        assertEquals(emptyList(), entering.flightFaults("entering", Motion.panel()) + leaving.flightFaults("leaving", Motion.flight()))
    }

    internal fun ComposeUiTest.glyphShown(centre: IntOffset): Float? {
        val map = onRoot().captureToImage().toPixelMap()
        val inDisc = map[centre.x, centre.y + with(density) { GLYPH_PROBE.roundToPx() }]
        val outside = map[centre.x, centre.y + with(density) { GLYPH_PROBE_OUTSIDE.roundToPx() }]
        if (!outside.near(BandedColors[0])) return null
        return maxOf(abs(inDisc.red - outside.red), abs(inDisc.green - outside.green), abs(inDisc.blue - outside.blue))
    }

    internal fun ComposeUiTest.flightAfter(button: String): List<FramedMedia> {
        val before = framedMedia()
        if (button == FULL_SCREEN) openViewer() else onNodeWithContentDescription(CLOSE).tap()
        return listOf(before) + List(CARD_RESIZE_MS / FRAME_MS + LANDED_FRAMES) {
            frame()
            framedMedia()
        }
    }

    internal fun ComposeUiTest.framedMedia(): FramedMedia {
        val map = capturedWithoutStrip().withoutHeaderShade(media?.headerShade ?: 0f, density.density)
        val frame = map.boundsOf(BandedColors.flatMap(::underShade)) ?: throw AssertionError("no media on screen")
        return FramedMedia(frame, map.boundsOf(underShade(BandedColors[0])))
    }

    internal fun PixelMap.boundsOf(colors: List<Color>): IntRect? = boundsOf(ColorMatch(colors, COLOR_SLACK))

    internal class FramedMedia(val frame: IntRect, val middle: IntRect?) {
        fun cropsToTheMiddle(): Boolean {
            val middle = middle ?: return false
            val side = minOf(frame.width, frame.height)
            return abs(middle.width - side) <= CROP_SLACK_PX && abs(middle.height - side) <= CROP_SLACK_PX &&
                abs(middle.center.x - frame.center.x) <= CROP_SLACK_PX && abs(middle.center.y - frame.center.y) <= CROP_SLACK_PX
        }

        override fun toString() = "frame $frame middle $middle"
    }

    internal fun List<FramedMedia>.flightFaults(name: String, spring: SpringSpec<Float>): List<String> {
        val from = first().frame
        val to = last().frame
        fun edges(rect: IntRect) = listOf(rect.left, rect.top, rect.right, rect.bottom)
        val travel = edges(to).zip(edges(from)) { a, b -> a - b }
        val longest = travel.indices.maxBy { abs(travel[it]) }
        val shares = map { (edges(it.frame)[longest] - edges(from)[longest]).toFloat() / travel[longest] }
        val faults = mutableListOf<String>()
        val offFrame = indices.filter { at ->
            val expected = edges(from).zip(travel) { edge, way -> edge + way * shares[at] }
            edges(this[at].frame).zip(expected).any { (edge, due) -> abs(edge - due) > FLIGHT_SLACK_PX }
        }
        if (offFrame.isNotEmpty()) {
            faults +=
                "$name: the edges of the media did not move together on frames $offFrame, e.g. ${this[offFrame.first()]} from $from to $to"
        }
        val uncropped = indices.filterNot { this[it].cropsToTheMiddle() }
        if (uncropped.isNotEmpty()) faults += "$name: the media did not fill its frame with a centre crop on frames $uncropped, e.g. ${this[uncropped.first()]}"
        return faults + shares.stepFaults(name, spring, abs(travel[longest]).toFloat())
    }

    internal fun springShare(spring: SpringSpec<Float>, frames: Int): Float {
        val atNanos = (FRAME_MS * frames).milliseconds.inWholeNanoseconds
        return spring.vectorize(Float.VectorConverter).getValueFromNanos(atNanos, AnimationVector1D(0f), AnimationVector1D(1f), AnimationVector1D(0f)).value
    }

    internal fun firstFrameShare(spring: SpringSpec<Float>): Float = springShare(spring, 1)

    internal fun Float.asShare() = "%.3f".format(this)

    internal fun List<Float>.stepFaults(name: String, spring: SpringSpec<Float>, travelPx: Float): List<String> {
        val steps = zipWithNext { a, b -> b - a }
        val faults = mutableListOf<String>()
        val backLimit = maxOf(STILL_SHARE, 1f / travelPx) + SHARE_EPSILON
        steps.forEachIndexed { at, step ->
            if (step < -backLimit) faults += "$name: the media went back ${(-step).asShare()} of its way on frame ${at + 1}"
        }
        val moving = steps.filter { it > STILL_SHARE }
        if (moving.isEmpty()) return faults + "$name: the media did not fly"
        val limit = firstFrameShare(spring) * TAKE_OFF_MARGIN
        if (moving.first() > limit) faults += "$name: the media jumped ${moving.first().asShare()} of its way on take-off, the spring allows ${limit.asShare()}"
        if (moving.last() > limit) faults += "$name: the media jumped ${moving.last().asShare()} of its way on landing, the spring allows ${limit.asShare()}"
        return faults
    }

    internal fun bandedPhotos(width: Int, height: Int) = List(2) { i ->
        val id = "banded_$i"
        val file = File(dir, "$id.jpg").apply { writeBytes(banded(width, height).encodeToData(EncodedImageFormat.JPEG)!!.bytes) }
        photoOf(id, start + 1.hours, start - (2 - i).hours / 60).copy(width = width * BAND_SCALE, height = height * BAND_SCALE).toShot(file.path)
    }

    internal fun bandedClips(width: Int, height: Int): List<SeriesItem> {
        val picture = banded(width, height).toComposeImageBitmap()
        cards = CardAmbient(FakeClipDecoder(still = { picture }, frame = { picture }, playhead = Duration.ZERO, length = 30.seconds, mutedShows = true))
        return List(2) { i -> clipOf("banded_$i", start + 1.hours, start - (2 - i).hours / 60).toReel("banded_$i.mp4") }
    }

    internal fun banded(width: Int, height: Int): SkiaImage {
        val side = minOf(width, height) * BAND_SCALE.toFloat()
        return Surface.makeRasterN32Premul(width * BAND_SCALE, height * BAND_SCALE).use { surface ->
            surface.canvas.clear(BandedColors[1].toArgb())
            surface.canvas.drawRect(
                SkiaRect.makeXYWH((width * BAND_SCALE - side) / 2, (height * BAND_SCALE - side) / 2, side, side),
                SkiaPaint().apply {
                    color =
                        BandedColors[0].toArgb()
                },
            )
            surface.makeImageSnapshot()
        }
    }

    internal fun ComposeUiTest.pausedClipTile(): Rect {
        openSeries(clips(), WidgetKind.CLIPS, opened = false)
        onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
        settle()
        val centre = onRoot().captureToImage().toPixelMap().clipBounds()!!.center
        onRoot().performTouchInput { click(Offset(centre.x.toFloat(), centre.y.toFloat())) }
        settle()
        return Rect(Offset(centre.x.toFloat(), centre.y.toFloat()), GLYPH_REACH_PX)
    }

    internal fun FrameTrace.whileOnClip(region: Rect): IntRange {
        val probes = listOf(region.topLeft, region.topRight, region.bottomLeft, region.bottomRight)
        val onClip = images.indices.filter { frame ->
            probes.all { at ->
                ClipMatch.at(images[frame], at.x.toInt(), at.y.toInt()) != 0L
            }
        }
        val from = onClip.firstOrNull() ?: throw AssertionError("the tile never covered $probes")
        return from..(from + onClip.withIndex().takeWhile { (i, frame) -> frame == from + i }.count() - 1)
    }

    internal fun PixelMap.clipBounds(): IntRect? = boundsOf(ClipMatch)

    internal fun PixelMap.photoBounds(fromY: Int = 0, runsOver: Int = 0): IntRect? = boundsOf(PhotoMatch, IntRect(0, fromY, width, height), runsOver)

    internal fun PixelMap.photoPixelsInCorners(photo: IntRect, side: Int): Int {
        val xs = listOf(photo.left until photo.left + side, photo.right - side until photo.right)
        val ys = listOf(photo.top until photo.top + side, photo.bottom - side until photo.bottom)
        return xs.sumOf { columns -> ys.sumOf { rows -> columns.sumOf { x -> rows.count { y -> PhotoMatch.at(this, x, y) != 0L } } } }
    }

    internal class DotsShown(val tile: Float?, val screen: Float?) {
        val gap get() = tile != null && screen != null && tile + screen < MIN_DOTS_SHOWN

        fun cutFrom(before: DotsShown) = steep(before.tile, tile) || steep(before.screen, screen)

        private fun steep(from: Float?, to: Float?) = from != null && to != null && abs(to - from) > MAX_DOTS_STEP

        override fun toString() = "${tile.shown()}/${screen.shown()}"

        private fun Float?.shown() = this?.let { "%.2f".format(it) } ?: "-"
    }

    internal class DotsPatch(private val dots: List<IntOffset>, private val around: List<IntOffset>, private val contrast: Float) {
        fun shownUnlessUnderPhoto(map: PixelMap): Float? {
            val seen = dots.filter { !map.photoAt(it) }
            val backdrop = around.filter { !map.photoAt(it) }
            if (seen.size < dots.size / 2 || backdrop.size < around.size / 2) return null
            return map.contrast(seen, backdrop) / contrast
        }

        companion object {
            fun of(map: PixelMap, ink: Color, columns: IntRange): DotsPatch {
                val dots = columns.flatMap { x -> (0 until map.height).filter { y -> map[x, y].near(ink) }.map { IntOffset(x, it) } }
                check(dots.size >= MIN_DOT_PIXELS) { "found ${dots.size} dot pixels of $ink" }
                val near = dots.flatMap { dot -> (-1..1).flatMap { dx -> (-1..1).map { dy -> IntOffset(dot.x + dx, dot.y + dy) } } }.toSet()
                val columnsAround = dots.minOf { it.x } - DOTS_MARGIN..dots.maxOf { it.x } + DOTS_MARGIN
                val rowsAround = dots.minOf { it.y } - DOTS_MARGIN..dots.maxOf { it.y } + DOTS_MARGIN
                val around = columnsAround.flatMap { x -> rowsAround.map { IntOffset(x, it) } }.filter { it !in near }
                return DotsPatch(dots, around, map.contrast(dots, around))
            }

            private fun PixelMap.photoAt(at: IntOffset) = PhotoColors.any { this[at.x, at.y].near(it) }

            private fun PixelMap.contrast(dots: List<IntOffset>, around: List<IntOffset>): Float {
                val background = around.map { this[it.x, it.y].luminance() }.sorted()[around.size / 2]
                return dots.map { abs(this[it.x, it.y].luminance() - background) }.average().toFloat()
            }

            private fun Color.near(color: Color) =
                abs(red - color.red) < COLOR_SLACK && abs(green - color.green) < COLOR_SLACK && abs(blue - color.blue) < COLOR_SLACK
        }
    }

    internal fun ComposeUiTest.aDownloadedTileCanBeTapped(item: SeriesItem) {
        val file = mutableStateOf<String?>(null)
        val state = elements {
            when (item) {
                is SeriesItem.Shot -> photo(item.photo)
                is SeriesItem.Reel -> clip(item.clip)
            }
        }
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        CardGrid(
                            MediaTiles.views(state),
                            GridKind.DETAIL,
                            file.value.takeIf { item is SeriesItem.Shot },
                            file.value.takeIf { item is SeriesItem.Reel },
                        )
                    }
                }
            }
        }
        settle()
        file.value = item.file
        settle()
        openViewer()
        settle()
        assertTrue(viewerUp(), "the downloaded media cannot be opened")
        assertTrue(showsDescription(CLOSE))
    }

    internal class LingerFrame(val viewerUp: Boolean, val height: Int) {
        override fun toString() = "${if (viewerUp) "up" else "gone"}/$height"
    }

    internal data class ViewerTurn(val first: ViewerPhase, val second: ViewerPhase?, val screenMoves: Boolean)

    internal fun ComposeUiTest.viewerUp() = media?.let { screen -> screen.flying || screen.opened.any { it.phase.fullScreen } } == true

    internal fun freshRegistry() = mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })

    internal fun ComposeUiTest.rotate(rotation: MutableState<SaveableStateRegistry?>) {
        val saved = checkNotNull(rotation.value).performSave()
        rotation.value = null
        frame()
        rotation.value = SaveableStateRegistry(saved) { true }
    }

    @Composable
    internal fun CardBacks() {
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(back)
            onDispose { dispatcher.removeInput(back) }
        }
        BackHandler { cardBacks++ }
    }

    internal fun ComposeUiTest.openTwoGrids(): Pair<MutableState<Revealing?>, MutableState<Revealing?>> {
        val items = photos()
        val state = elements { photo(items.last().photo) }
        val series = TileSeries(items, emptySet()) { viewed += it.id }
        val row = mutableStateOf<Revealing?>(null)
        val detail = mutableStateOf<Revealing?>(null)
        mainClock.autoAdvance = false
        setContent {
            CardBacks()
            TileTime(start, *LocalCardAmbient providesWithMedia cards, LocalHaptics provides haptics) {
                MaterialTheme(lightColorScheme(primary = RingApartFromPhotos)) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                        WithFullScreen(true) {
                            LocalMediaScreen.current?.let { screen -> LaunchedEffect(screen) { media = screen } }
                            Column {
                                CardGrid(
                                    RowPhotoTile.views(state),
                                    GridKind.ROW,
                                    items.last().file,
                                    null,
                                    Modifier.testTag(ROW_GRID),
                                    reveal = row.value,
                                    series = series,
                                )
                                CardGrid(
                                    MediaTiles.views(state),
                                    GridKind.DETAIL,
                                    items.last().file,
                                    null,
                                    Modifier.testTag(DETAIL_GRID),
                                    reveal = detail.value,
                                    series = series,
                                )
                            }
                        }
                    }
                }
            }
        }
        settle()
        return row to detail
    }

    internal fun runDesktopUiTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(DesktopWindow) { block() }

    internal fun runPhoneUiTest(block: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(PhoneWindow) { block() }

    internal fun photos(expiresIn: Duration = 1.hours) = PhotoColors.mapIndexed { i, color ->
        val id = "photo_$i"
        val file = File(dir, "$id.jpg").apply { writeBytes(PhotoJpegs.getValue(color)) }
        photoOf(id, start + expiresIn, start - (PhotoColors.size - i).hours / 60).toShot(file.path)
    }

    internal fun clips(): List<SeriesItem> {
        cards = CardAmbient(coloredClips())
        return ClipColors.indices.map { i ->
            clipOf("clip_$i", start + 1.hours, start - (ClipColors.size - i).hours / 60).toReel("clip_$i.mp4")
        }
    }

    internal fun ComposeUiTest.openSeries(
        items: List<SeriesItem>,
        opens: WidgetKind,
        opened: Boolean = true,
        direction: LayoutDirection = LayoutDirection.Ltr,
        shape: TileShape? = null,
        listLead: Dp? = null,
        cardWidth: Dp? = null,
        tiles: List<Widget> = MediaTiles,
        rotation: MutableState<SaveableStateRegistry?>? = null,
        drawnAlpha: Float = 1f,
        beside: ElementsBuilder.() -> Unit = {},
    ): MutableState<Revealing?> {
        val photos = items.filterIsInstance<SeriesItem.Shot>()
        val clips = items.filterIsInstance<SeriesItem.Reel>()
        val state = elements {
            photos.lastOrNull()?.let { photo(it.photo) }
            clips.lastOrNull()?.let { clip(it.clip) }
            beside()
        }
        val series = TileSeries(items, emptySet()) { viewed += it.id }
        val reveal = mutableStateOf<Revealing?>(null)
        if (opened) reveal.value = Revealing(opens, opens = true, onDone = { reveal.value = null })
        mainClock.autoAdvance = false
        setContent {
            CardBacks()
            Hosted(rotation != null, rotation?.value) {
                TileTime(
                    start,
                    *LocalCardAmbient providesWithMedia cards,
                    LocalLayoutDirection provides direction,
                    LocalHaptics provides haptics,
                    LocalTilesShown provides tilesShown,
                ) {
                    MaterialTheme(lightColorScheme(primary = RingApartFromPhotos)) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            WithFullScreen(true) {
                                LocalMediaScreen.current?.let { screen ->
                                    LaunchedEffect(screen) {
                                        media = screen
                                        snapshotFlow { screen.opened.firstOrNull()?.phase }.collect {
                                            if (it != null &&
                                                it != phases.lastOrNull()
                                            ) {
                                                phases += it
                                            }
                                        }
                                    }
                                }
                                val grid = @Composable {
                                    Box((cardWidth?.let { Modifier.width(it) } ?: Modifier).onSizeChanged { gridHeight = it.height }.alpha(drawnAlpha)) {
                                        CompositionLocalProvider(LocalDrawnAlpha provides { drawnAlpha }) {
                                            CardGrid(
                                                tiles.map {
                                                    it.copy(shape = shape ?: it.shape)
                                                }.views(state),
                                                GridKind.DETAIL,
                                                photos.lastOrNull()?.file,
                                                clips.lastOrNull()?.file,
                                                reveal = reveal.value,
                                                series = series,
                                                frozenAt = regridAt.value,
                                                stageRims = rims,
                                            )
                                        }
                                    }
                                }
                                if (!roomShown.value) {
                                    Spacer(Modifier.fillMaxSize())
                                } else if (listLead == null) {
                                    grid()
                                } else {
                                    LazyColumn(Modifier.fillMaxSize()) {
                                        item { Spacer(Modifier.height(listLead)) }
                                        item { grid() }
                                        item { Spacer(Modifier.height(OFF_SCREEN_TAIL)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        settle()
        return reveal
    }

    internal fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        frames.value += 1
    }

    internal fun ComposeUiTest.settle() = repeat(SETTLE_FRAMES) { frame() }

    internal fun ComposeUiTest.stepForward() {
        swipeAcross()
        settle()
    }

    internal fun ComposeUiTest.swipeAcross() = onRoot().performTouchInput {
        val y = height * 0.3f
        swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), durationMillis = 200)
    }

    internal fun ComposeUiTest.swipeDown() = onRoot().performTouchInput {
        swipe(Offset(width * 0.5f, height * 0.3f), Offset(width * 0.5f, height * 0.8f), durationMillis = 200)
    }

    internal fun SemanticsNodeInteraction.tap() = performTouchInput { click() }

    internal fun ComposeUiTest.photoTop(): Int? = photoBounds()?.top

    internal fun ComposeUiTest.photoBounds(): IntRect? = capturedWithoutStrip().photoBounds()

    internal fun ComposeUiTest.dragDownAndHold(by: Dp) {
        onRoot().performTouchInput { down(center) }
        frame()
        repeat(DRAG_FRAMES) { step ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, by.toPx() * (step + 1) / DRAG_FRAMES)) }
            frame()
        }
        onRoot().performTouchInput { up() }
    }

    internal fun ComposeUiTest.openViewer() {
        if (!viewerUp()) {
            val tile = (
                onAllNodesWithContentDescription(
                    "Photo",
                ).fetchSemanticsNodes() + onAllNodesWithContentDescription("Clip").fetchSemanticsNodes()
                ).first()
            onRoot().performTouchInput { click(tile.boundsInRoot.center) }
        }
    }

    internal fun ComposeUiTest.goFullScreen() {
        openViewer()
        settle()
    }

    internal fun ComposeUiTest.assertNoGlitch(name: String, action: ComposeUiTest.() -> Unit) {
        action()
        // The tile takes over after the viewer is down, so its handoff is recorded too.
        var landed = 0
        val recorded = buildList {
            repeat(RECORDED_FRAMES + LANDING_FRAMES) {
                frame()
                if (viewerUp()) {
                    add(onRoot().captureToImage())
                } else if (isNotEmpty() && landed++ < LANDING_FRAMES) {
                    add(onRoot().captureToImage())
                }
            }
        }
        assertTrue(recorded.size >= 3, "$name recorded fewer than three viewer frames")
        val found = glitches(recorded.map { it.toPixelMap() })
        if (found.isEmpty()) return
        val strip = saveStrip(name, recorded, found.first())
        throw AssertionError("$name: ${found.take(3).joinToString()}${if (found.size > 3) " and ${found.size - 3} more" else ""}; frames in $strip")
    }

    internal fun ComposeUiTest.framesShowing(color: Color, action: ComposeUiTest.() -> Unit): List<Int> {
        action()
        return (0 until RECORDED_FRAMES).filter {
            frame()
            capturedWithoutStrip().count(color) > MIN_SEEN_PIXELS
        }
    }

    internal fun saveStrip(name: String, recorded: List<ImageBitmap>, glitch: Glitch): File {
        val shown = recorded.subList((glitch.from - 1).coerceAtLeast(0), (glitch.to + 2).coerceAtMost(recorded.size))
        val width = shown.first().width
        val height = shown.first().height
        val out = File("../../../unsynced/media-flicker/$name.png").apply { parentFile.mkdirs() }
        Surface.makeRasterN32Premul(width * shown.size, height).use { surface ->
            shown.forEachIndexed { i, frame -> surface.canvas.drawImage(SkiaImage.makeFromBitmap(frame.asSkiaBitmap()), (i * width).toFloat(), 0f) }
            out.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        return out.absoluteFile
    }

    internal fun PixelMap.count(color: Color): Int {
        val match = ColorMatch(listOf(color), COLOR_SLACK)
        var found = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (match.at(this, x, y) != 0L) found++
            }
        }
        return found
    }

    internal fun Color.near(color: Color) = abs(red - color.red) < COLOR_SLACK && abs(green - color.green) < COLOR_SLACK && abs(blue - color.blue) < COLOR_SLACK

    internal fun PixelMap.inkOf(color: Color): Float {
        val mean = (color.red + color.green + color.blue) / 3f
        val axis = floatArrayOf(color.red - mean, color.green - mean, color.blue - mean)
        val length = axis.sumOf { (it * it).toDouble() }.toFloat()
        var ink = 0f
        for (x in 0 until width) {
            for (y in 0 until height) {
                val pixel = this[x, y]
                val around = (pixel.red + pixel.green + pixel.blue) / 3f
                val along = ((pixel.red - around) * axis[0] + (pixel.green - around) * axis[1] + (pixel.blue - around) * axis[2]) / length
                ink += along.coerceIn(0f, 1f)
            }
        }
        return ink
    }

    // Starts a few frames late from where it is asked to and brightens as it plays, so a player built anew from the first frame jumps back to the darker start.
    internal fun coloredClips(endsAfter: Int? = null) = FakeClipDecoder(
        still = { file -> solid(still(colorOf(file))) },
        mutedShows = true,
        playing = { file, from, show ->
            val shownFrom = frames.value + DECODE_FRAMES
            val skipped = ((from ?: Duration.ZERO) / FRAME).toLong()
            val length = endsAfter?.let { FRAME * it } ?: 30.seconds
            frames.first { frame ->
                val played = frame - shownFrom + skipped
                if (frame >=
                    shownFrom
                ) {
                    show(
                        solid(lerpColor(still(colorOf(file)), colorOf(file), (played.toFloat() / BRIGHTENING_FRAMES).coerceAtMost(1f))),
                        FRAME * played.toInt(),
                        length,
                    )
                }
                endsAfter != null && played >= endsAfter
            }
        },
    )

    internal fun colorOf(file: String) = ClipColors[file.removePrefix("clip_").removeSuffix(".mp4").toInt()]

    internal companion object {
        val OFF_SCREEN_TAIL = 3000.dp
        val SHORT_DRAG = 60.dp
        val PULLED_FAR = 400.dp
        const val BEHIND_PX = 2
        const val DARKENED = 0.01f
        const val STRIP_THUMB_WIDTH = 60
        val DISMISS_PAST = 150.dp
        val HELD_LOW = 400.dp
        val FAST_FIRST_MOVE = 120.dp
        val DISMISS_BACK = (-60).dp
        const val MID_FLIGHT_FRAMES = 4
        const val LOOKS_LANDED_FRAMES = 20
        val SIDE_SWIPE_STEP = 3.dp
        const val SWIPED_FLIGHT_FRAMES = 16
        const val MIN_CAUGHT_FRAMES = 3
        const val HELD_FLIGHT_FRAMES = 24
        const val HELD_AFTER_FRAMES = 8
        val HELD_STEP = 7.dp
        const val EARLY_FLING_FRAMES = 3
        val EARLY_FLING_STEP = 90.dp
        const val PAGING_FRAMES = 2
        const val STILL_FRAMES_ALLOWED = 2
        const val PILL_AT = 200f
        const val PILL_SIDE = 40f
        val FLIGHT_DRAG_STEP = 6.dp
        val FLING_STEP = 30.dp
        const val DRAG_FRAMES = 20
        const val CLOSE = "Close"
        const val ROW_GRID = "row_grid"
        const val DETAIL_GRID = "detail_grid"
        const val TILE_PROBE = 20f
        const val LINGER_WAIT_FRAMES = 170
        const val LINGER_FRAMES = 140
        const val FULL_SCREEN = "Full screen"
        const val EXIT_FULL_SCREEN = "Exit full screen"
        const val SETTLE_FRAMES = 60
        const val OPEN_FRAMES = 30
        const val CLOSE_FLIGHT_FRAMES = 22
        const val MOUNT_FRAMES = 1
        const val GROW_FRAMES = 40
        const val STAGE_MOUNT_FRAMES = 3
        const val PHASE_CHANGES_ON_CLOSE = 2
        const val GROW_STEP_MS = 8L
        const val TILE_CHROME_FRAMES = 12
        const val TILE_CHROME_BY = 3
        const val GLYPH_REACH_PX = 28f
        const val RETURN_FRAMES = 90
        const val MIN_CHROME_INK = 0.1f
        const val FULL_PULL_PX = 640f
        const val PULL_STEPS = 8
        const val VIEWER_UP = "viewer up"
        const val MIN_BACKDROP = 0.1f
        const val GLYPH_INSIDE_PX = 16f
        const val GLYPH_STROKE_PX = 6f
        const val GLYPH_OUTSIDE_PX = 40f
        const val RIM_FROM_EDGE_PX = 5f
        val ChromeTags = listOf(CLIP_GLYPH_TAG, PLAYBACK_RIM_TAG, PLAYBACK_EDGE_TAG)
        const val RIM_REFERENCE_PX = 12f
        const val LINE_FROM_END_PX = 20f
        const val LINE_REFERENCE_PX = 12f
        const val GRID_FRAMES = 6
        const val COLOR_SLACK = 0.06f
        const val MIN_SEEN_PIXELS = 100
        const val BADGE_CORNER_PX = 18
        const val RIM_BAND_PX = 5
        const val FRAME_CLEAR_PX = 8
        const val FRAME_TINT = 0.01f
        val FrameRows = 1..4
        const val RECORDED_FRAMES = 60
        const val LANDING_FRAMES = 40
        const val COVER_STEP = 0.5f
        const val FRAME_MS = 16
        const val LONG_PRESS_FRAMES = 40
        const val CLOVER_CORNER = 0.08f
        const val FLIGHT_SLACK_PX = 4
        const val SIGHT_STRIP_PX = 6
        const val STRAY_FLIGHT_TIMEOUT_MS = 60_000L
        const val DECODE_FRAMES = 6L
        const val PHOTO_WIDTH = 2000
        const val PHOTO_HEIGHT = 1500
        const val BRIGHTENING_FRAMES = 60
        val FRAME = 16.milliseconds
        val LandscapeWindow = Size(640f, 360f)
        val DesktopWindow = Size(1100f, 900f)
        val NarrowDesktopWindow = Size(800f, 900f)
        val Lightbox = IntRect(IntOffset(285, 90), IntSize(531, 720))
        const val BOX_EDGE_PROBE = 6
        const val MAX_BOX_EDGE_CONTRAST = 0.03f
        const val BAND_SCALE = 100
        val GLYPH_PROBE = 17.dp
        val GLYPH_PROBE_OUTSIDE = 32.dp
        const val MIN_GLYPH_TINT = 0.2f
        const val MIN_COVERED_FRAMES = 4
        const val MAX_GLYPH_STEP = 0.5f
        const val MIN_PULLED_GLYPH = 0.5f
        const val CROP_SLACK_PX = 6
        const val LANDED_FRAMES = 8
        const val CORNER_SLACK_PX = 3f
        const val CORNER_STEP_PX = 9f
        const val CORNER_SQUARE_DISTANCE = 0.05f
        const val MAX_BACKDROP_SPREAD = 0.05f
        val CORNER_BOX = 36.dp
        const val STILL_SHARE = 0.002f
        const val SHARE_EPSILON = 1e-5f
        const val TAKE_OFF_MARGIN = 1.25f
        const val SHADE_STEPS = 7
        val BandedColors = listOf(Color(0xFFE53935), Color(0xFF1E88E5))
        val LANDSCAPE_CARD = 200.dp
        val LIST_LEAD = 120.dp
        val DOTS_LEAD = 250.dp
        const val DOTS_MARGIN = 3
        const val MIN_DOT_PIXELS = 20
        const val MIN_DOTS_SHOWN = 0.5f
        const val MAX_DOTS_STEP = 0.35f
        val RingApartFromPhotos = Color.Black
        val PhotoColors = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color(0xFFFDD835))
        val ClipColors = listOf(Color(0xFFFF00FF), Color(0xFF00FFFF), Color(0xFFFF8800))
        private val PhotoJpegs by lazy {
            PhotoColors.associateWith { color ->
                Surface.makeRasterN32Premul(PHOTO_WIDTH, PHOTO_HEIGHT).use { surface ->
                    surface.canvas.clear(color.toArgb())
                    surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes
                }
            }
        }
        val PhotoMatch = ColorMatch(PhotoColors, COLOR_SLACK)
        val ClipMatch = ColorMatch(ClipColors + ClipColors.map(::still), COLOR_SLACK)
        val QuadrantColors = listOf(Color(0xFFFF00FF), Color(0xFF00FFFF))
        const val QUADRANT_SLACK = 0.02f
        const val GROWING_CORNER_FROM = 0.3f
        const val GROWING_CORNER_STEP = 0.01f
        const val GROWING_CORNER_TO = 0.8f
        const val PLAYED_BEFORE_LEAVING = 30
        val MediaTiles = listOf(
            tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)),
        )
        val RowPhotoTile = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 1)))
        val TwoPhotoTiles = MediaTiles + tile(WidgetKind.PHOTOS, Place(col = 2, row = 0, cols = 2, rows = 2))
        val MeterTiles = listOf(
            tile(WidgetKind.MEASURE, Place(col = 2, row = 0, cols = 2, rows = 1), source = "cpu"),
            tile(WidgetKind.MEASURE, Place(col = 2, row = 1, cols = 2, rows = 1), source = "ram"),
        )

        fun still(color: Color) = Color(color.red * 0.5f, color.green * 0.5f, color.blue * 0.5f)
        fun underShade(color: Color) = listOf(ScreenBackdrop.copy(alpha = MediaShade.alpha), MediaDim).flatMap { shade ->
            List(SHADE_STEPS + 1) { shade.copy(alpha = shade.alpha * it / SHADE_STEPS).compositeOver(color) }
        }

        fun solid(color: Color, side: Int = 8) = ImageBitmap(side, side).apply {
            Canvas(this).drawRect(
                0f,
                0f,
                side.toFloat(),
                side.toFloat(),
                Paint().apply {
                    this.color =
                        color
                },
            )
        }

        fun solidMap(color: Color) = solid(color, side = 128).toPixelMap()

        fun lerpColor(from: Color, to: Color, t: Float) = Color(
            from.red + (to.red - from.red) * t,
            from.green + (to.green - from.green) * t,
            from.blue + (to.blue - from.blue) * t,
        )
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaFlickerTest : MediaFlickerRig() {
    @Test
    fun aTileClosedFromFullScreenOnAnotherPhotoDoesNotCutToItsOwnPhoto() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        assertNoGlitch("close-fullscreen-on-another-photo") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun aTileClosedOnAnotherPhotoKeepsThatPhotoInsteadOfChangingBackToItsCover() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        onNodeWithContentDescription(CLOSE).tap()
        val changedBack = (0 until RECORDED_FRAMES + LANDING_FRAMES).filter {
            frame()
            !viewerUp() && onRoot().captureToImage().toPixelMap().count(PhotoColors[0]) > MIN_SEEN_PIXELS
        }
        assertEquals(emptyList(), changedBack, "the tile changed back to its first photo after closing on the second")
        assertTrue(onRoot().captureToImage().toPixelMap().count(PhotoColors[1]) > MIN_SEEN_PIXELS, "the tile does not show the photo it was closed on")
    }

    @Test
    fun closingOneMediaTileOnAnotherPhotoLeavesThePhotoOfTheOtherTile() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, tiles = TwoPhotoTiles)
        val tileCentres = listOf(Offset(0.25f, 0.06f), Offset(0.75f, 0.06f))
        fun shown(): List<Int> {
            val map = onRoot().captureToImage().toPixelMap()
            return tileCentres.map { at ->
                val pixel = map[(map.width * at.x).toInt(), (map.height * at.y).toInt()]
                PhotoColors.indexOfFirst { pixel.near(it) }
            }
        }
        fun shownAfterClosing(tile: Int, pages: Int): Set<List<Int>> {
            onRoot().performTouchInput { click(Offset(width * tileCentres[tile].x, height * tileCentres[tile].y)) }
            settle()
            repeat(pages) { stepForward() }
            onNodeWithContentDescription(CLOSE).tap()
            return (0 until RECORDED_FRAMES + LANDING_FRAMES).mapNotNullTo(mutableSetOf()) {
                frame()
                if (viewerUp()) null else shown()
            }
        }
        assertEquals(listOf(0, 0), shown())
        assertEquals(setOf(listOf(0, 1)), shownAfterClosing(tile = 1, pages = 1), "the second tile closed on photo 1")
        assertEquals(setOf(listOf(2, 1)), shownAfterClosing(tile = 0, pages = 2), "the first tile closed on photo 2")
    }

    @Test
    fun openingAnUnseenPhotoFromOneMediaTileLeavesTheOtherTilesOfTheCard() = runPhoneUiTest {
        val agent = SampleAgent(DemoClock())
        val nora = checkNotNull(roomUi(agent.model.value, Sample.friends, DEMO_START)).cards.filterIsInstance<PersonUi>().single { it.account == Sample.nora }
        val shots = PhotoColors.indices.map { photoOf("0$it", start + 1.hours, start - (PhotoColors.size - it).hours) }
        val state = elements { shots.forEach { photo(it) } }
        val person = nora.copy(card = nora.card.copy(row = RowPhotoTile.views(state), detail = TwoPhotoTiles.views(state), posts = emptyList()))
        val seen = MemorySeenMedia()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val files = MediaFiles(agent, scope)
            photos().forEachIndexed { i, item -> files.lend("0$i", checkNotNull(item.file)) }
            mainClock.autoAdvance = false
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(start, LocalRunner provides runner, LocalSeenMedia provides seen, *LocalCardAmbient providesWithMedia cards) {
                    MaterialTheme(lightColorScheme()) {
                        MediaScreenLayout {
                            media = LocalMediaScreen.current
                            PersonCard(person, media = files, openAtStart = true)
                        }
                    }
                }
            }
            settle()
            val tiles = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().map { it.boundsInRoot.center }
            fun shown(): List<Int> {
                val map = onRoot().captureToImage().toPixelMap()
                return tiles.map { at -> PhotoColors.indexOfFirst { map[at.x.toInt(), at.y.toInt()].near(it) } }
            }
            assertEquals(listOf(0, 0, 0), shown())
            onRoot().performTouchInput { click(tiles.last()) }
            settle()
            stepForward()
            onNodeWithContentDescription(CLOSE).tap()
            repeat(RECORDED_FRAMES + LANDING_FRAMES) { frame() }
            assertEquals(setOf("00", "01"), seen.expiries.value.keys)
            assertEquals(listOf(0, 0, 1), shown(), "the row tile, the untouched detail tile and the tile closed on photo 1")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aTileReopenedAfterClosingOnAnotherPhotoOpensOnThePhotoItShows() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        val opening = framesShowing(PhotoColors[0]) { openViewer() }
        assertEquals(emptyList(), opening, "the reopened tile showed its first photo on these frames instead of the one it showed")
        assertTrue(capturedWithoutStrip().count(PhotoColors[1]) > MIN_SEEN_PIXELS, "the viewer did not open on the photo the tile showed")
    }

    @Test
    fun aTileClosedFromFullScreenOnAnotherClipDoesNotCutToItsOwnClip() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        assertNoGlitch("close-fullscreen-on-another-clip") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun thePillThumbOnAFadedCardKeepsItsColourThroughProxyRemoval() = runPhoneUiTest {
        val agent = SampleAgent(DemoClock())
        val person = checkNotNull(roomUi(agent.model.value, Sample.friends, DEMO_START)).cards
            .filterIsInstance<PersonUi>().single { it.account == Sample.nora }.let {
                it.copy(card = it.card.copy(posts = it.card.posts.filter { post -> post.element.photo != null }))
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val files = MediaFiles(agent, scope)
            val photo = checkNotNull(photos().first().file)
            person.card.posts.forEach { files.lend(it.postId, photo) }
            mainClock.autoAdvance = false
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(DEMO_START, LocalRunner provides runner, *LocalCardAmbient providesWithMedia cards, LocalDrawnAlpha provides { 0.8f }) {
                    MaterialTheme(lightColorScheme()) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                            MediaScreenLayout {
                                media = LocalMediaScreen.current
                                PersonCard(person.copy(example = true), media = files)
                            }
                        }
                    }
                }
            }
            settle()
            val thumb = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().last().boundsInRoot.roundToIntRect()
            val centre = IntRect(thumb.left + thumb.width / 4, thumb.top + thumb.height / 4, thumb.right - thumb.width / 4, thumb.bottom - thumb.height / 4)
            onRoot().captureToImage()
            onNodeWithTag(FRESH_PILL_TAG, useUnmergedTree = true).tap()
            settle()
            onNodeWithContentDescription(CLOSE).tap()
            val recorded = mutableListOf<ImageBitmap>()
            var lastFlight = -1
            repeat(RECORDED_FRAMES + LANDING_FRAMES) {
                frame()
                recorded += onRoot().captureToImage()
                if (viewerUp() || media?.flying == true) lastFlight = recorded.lastIndex
            }
            assertTrue(lastFlight >= 0 && lastFlight < recorded.lastIndex, "the pill flight did not hand over")
            assertTrue(media?.opened?.isEmpty() == true, "the pill proxy was not removed")
            val rest = recorded.last().toPixelMap()
            val changed = (lastFlight..recorded.lastIndex).map { index ->
                index to Landing(recorded[index].toPixelMap(), rest).changedIn(centre, slack = 8f / 255)
            }.filter { it.second > 0 }
            saveStrip(
                "faded-pill-landing",
                recorded,
                Glitch(
                    GlitchKind.FLASH,
                    lastFlight,
                    (lastFlight + 2).coerceAtMost(recorded.lastIndex),
                    changed.firstOrNull()?.second ?: 0,
                    centre.center.let { Offset(it.x.toFloat(), it.y.toFloat()) },
                ),
            )
            assertEquals(emptyList(), changed, "the faded pill thumb changes colour through proxy removal")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun theThumbAFriendsPillOpensDoesNotJumpOverItsNeighbour() = runPhoneUiTest { assertOpenedThumbKeepsItsPlace(opensNewest = false) }

    @Test
    fun theThumbYourOwnPillOpensDoesNotJumpOverItsNeighbour() = runPhoneUiTest { assertOpenedThumbKeepsItsPlace(opensNewest = true) }

    private fun ComposeUiTest.assertOpenedThumbKeepsItsPlace(opensNewest: Boolean) {
        val items = photos().take(2)
        mainClock.autoAdvance = false
        setContent {
            var opened by remember { mutableStateOf<String?>(null) }
            val series = remember { TileSeries(items, emptySet()) }
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme(darkColorScheme()) {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        val size = DpSize(ThumbSize - ThumbRing * 2, ThumbSize - ThumbRing * 2)
                        val viewing = opened?.let { rememberMediaViewing(series, it, size, { opened = null }) }
                        viewing?.Registers()
                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                            FreshPill(
                                pillStack(items, emptySet(), opensNewest),
                                expands = false,
                                onOpen = { opened = it?.id },
                                viewing = { viewing },
                            )
                        }
                    }
                }
            }
        }
        settle()
        val thumbs = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true)
        val bounds = thumbs.fetchSemanticsNodes().map { it.boundsInRoot }
        val (opened, neighbour) = if (opensNewest) bounds.sortedByDescending { it.left } else bounds.sortedBy { it.left }
        val ring = with(density) { ThumbRing.toPx() }
        val shared = buildList {
            for (x in maxOf(opened.left, neighbour.left).toInt()..minOf(opened.right, neighbour.right).toInt()) {
                for (y in opened.top.toInt()..opened.bottom.toInt()) {
                    val at = Offset(x + 0.5f, y + 0.5f)
                    if ((at - neighbour.center).getDistance() < neighbour.width / 2 - 1 &&
                        (at - opened.center).getDistance() < opened.width / 2 - ring - 1
                    ) {
                        add(x to y)
                    }
                }
            }
        }
        val recorded = mutableListOf(onRoot().captureToImage())
        fun record() = repeat(RECORDED_FRAMES + LANDING_FRAMES) {
            frame()
            recorded += onRoot().captureToImage()
        }
        thumbs[bounds.indexOf(opened)].tap()
        record()
        assertTrue(viewerUp(), "the thumb did not open the viewer")
        onNodeWithContentDescription(CLOSE).tap()
        record()
        assertTrue(!viewerUp() && media?.flying != true, "the flight did not land")
        val pixels = recorded.map { it.toPixelMap() }
        val whole = channelDistance(PhotoColors[0].toArgb(), PhotoColors[1].toArgb())
        val steps = pixels.zipWithNext { a, b ->
            shared.map { (x, y) -> channelDistance(a[x, y].toArgb(), b[x, y].toArgb()).toFloat() }.average()
        }
        val jumps = steps.withIndex().filter { it.value > whole * COVER_STEP }.map { it.index to (it.value / whole * 100).toInt() }
        assertEquals(emptyList(), jumps, "the thumb jumps over its neighbour: frame to percent of a whole swap")
    }

    @Test
    fun pagingInFullScreenDoesNotBuildATileRim() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        val built = rims.built
        composedFrames(RECORDED_FRAMES) {
            frames.value += 1
            if (it == 0) swipeAcross()
        }
        assertEquals(built, rims.built, "fullscreen paging must not build a tile rim")
        assertEquals(listOf("photo_0", "photo_1"), viewed, "the fullscreen page change must land on the next photo")
    }

    @Test
    fun aTapWhileTheViewerClosesLeavesItClosed() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        onNodeWithContentDescription(CLOSE).tap()
        repeat(MID_FLIGHT_FRAMES) { frame() }
        onRoot().performTouchInput { click(center) }
        settle()
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun aFastFirstMoveDownPullsThePhotoInsteadOfLeavingItStillUntilTheNextMove() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        val rest = photoTop() ?: throw AssertionError("full screen shows no photo")
        var expected = 0f
        onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, FAST_FIRST_MOVE.toPx()))
            expected = FAST_FIRST_MOVE.toPx() - viewConfiguration.touchSlop - FLIGHT_SLACK_PX
        }
        repeat(DRAG_FRAMES) { frame() }
        val pulled = (photoTop() ?: rest) - rest
        assertTrue(pulled >= expected, "the photo moved $pulled px for a first move of $FAST_FIRST_MOVE, expected at least $expected")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun theCardBehindDoesNotDarkenAgainWhileAPulledPhotoFliesHome() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        dragDownAndHold(PULLED_FAR)
        val brightness = List(RECORDED_FRAMES) {
            frame()
            onRoot().captureToImage().toPixelMap()[BEHIND_PX, BEHIND_PX].luminance()
        }
        val darkened = brightness.zipWithNext().filter { (before, after) -> after < before - DARKENED }
        assertTrue(darkened.isEmpty(), "the card darkened again on the way home: $brightness")
    }

    @Test
    fun draggingPastTheDismissDistanceAndBackTicksOnceEachWay() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        buzzes.clear()
        onRoot().performTouchInput { down(center) }
        frame()
        var at = 0.dp
        listOf(DISMISS_PAST, DISMISS_BACK).forEach { to ->
            repeat(DRAG_FRAMES) { step ->
                val dy = at + (to - at) * (step + 1) / DRAG_FRAMES
                onRoot().performTouchInput { moveTo(center + Offset(0f, dy.toPx())) }
                frame()
            }
            at = to
        }
        onRoot().performTouchInput { up() }
        assertEquals(listOf(Haptic.SWIPE_ARMED.token.compose, Haptic.SWIPE_DISARMED.token.compose), buzzes)
    }

    @Test
    fun aPhotoWhoseTileLeftTheScreenLeavesDownwardsWithAFade() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, listLead = LIST_LEAD)
        goFullScreen()
        settle()
        val rest = photoTop()
        onNode(hasScrollAction()).performScrollToIndex(2)
        val tops = List(RECORDED_FRAMES) {
            frame()
            photoTop()
        }
        assertTrue(tops.first() != null, "the photo is still there the frame after its tile left")
        assertTrue(tops.filterNotNull().last() > rest!!, "it moved down: $tops")
        assertEquals(null, tops.last(), "it faded out")
    }

    @Test
    fun aPhotoWhoseRoomChangedLeavesDownwardsWithAFade() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        val rest = photoTop()
        roomShown.value = false
        val tops = List(RECORDED_FRAMES) {
            frame()
            photoTop()
        }
        assertTrue(tops.first() != null, "the photo is still there the frame after its room went")
        assertTrue(tops.filterNotNull().last() > rest!!, "it moved down: $tops")
        assertEquals(null, tops.last(), "it faded out")
    }

    @Test
    fun aTileOpensAndClosesWithoutComposingTheGridOrItsTilesWhileItMoves() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        val closedHeight = onRoot().captureToImage().toPixelMap().photoBounds()!!.height
        val opening = composedFrames(OPEN_FRAMES) {
            frames.value += 1
            if (it ==
                0
            ) {
                onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
            }
        }
        opening.assertCalm(setOf("CardGrid", "WidgetTile"), perFrame = Int.MAX_VALUE, afterFrame = MOUNT_FRAMES)
        settle()
        assertTrue(
            onRoot().captureToImage().toPixelMap().photoBounds()!!.height > closedHeight * 3 / 2,
            "the tile did not open: ${onRoot().captureToImage().toPixelMap().photoBounds()} from $closedHeight",
        )
        val closing = composedFrames(CLOSE_FLIGHT_FRAMES) {
            frames.value += 1
            if (it == 0) onNodeWithContentDescription(CLOSE).tap()
        }
        closing.assertCalm(setOf("CardGrid", "WidgetTile"), perFrame = Int.MAX_VALUE, afterFrame = MOUNT_FRAMES)
        settle()
        assertEquals(closedHeight, onRoot().captureToImage().toPixelMap().photoBounds()!!.height, "the tile did not close")
    }

    @Test
    fun aTilePressComposesTheGridOnceBeforeItMoves() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        val opening = composedFrames(OPEN_FRAMES) {
            frames.value += 1
            if (it ==
                0
            ) {
                onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
            }
        }
        val grid = opening.framesComposing("CardGrid", afterFrame = -1)
        val tiles = opening.framesComposing("WidgetTile", afterFrame = -1)
        assertEquals(listOf(0), grid.filter { it < GRID_FRAMES }, "the grid recomposed after the press frame: $grid")
        assertEquals(listOf(0), tiles.filter { it < GRID_FRAMES }, "the tiles recomposed after the press frame: $tiles")
    }

    @Test
    fun aPhotoTileGrowsAndReturnsFromFullScreenWithoutRimBuildsOrStageRecomposes() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        val built = rims.built
        val growing = composedFrames(GROW_FRAMES, stepMs = GROW_STEP_MS) {
            if (it ==
                0
            ) {
                onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
            }
        }
        assertEquals(emptyList(), growing.framesComposing("MediaStage", afterFrame = STAGE_MOUNT_FRAMES), "the stage recomposed while the tile grew")
        settle()
        goFullScreen()
        val viewer = checkNotNull(media).opened.single { it.phase.fullScreen }
        val phaseBefore = mutableListOf<ViewerPhase>()
        val returning = composedFrames(GROW_FRAMES, stepMs = GROW_STEP_MS) {
            phaseBefore += viewer.phase
            if (it == 0) onNodeWithContentDescription(CLOSE).tap()
        }
        phaseBefore += viewer.phase
        val closedFrame = phaseBefore.indexOf(ViewerPhase.Closed).let { if (it < 0) GROW_FRAMES else it - 1 }
        assertEquals(
            emptyList(),
            returning.framesComposing("MediaStage", afterFrame = STAGE_MOUNT_FRAMES).filter { it < closedFrame },
            "the stage recomposed on the return from full screen",
        )
        assertEquals(built, rims.built, "a photo tile never uses its rim, yet one was built")
    }

    @Test
    fun closingTheViewerRecomposesOnlyTheViewedTileOncePerPhaseChange() = runPhoneUiTest {
        openSeries(
            photos(),
            WidgetKind.PHOTOS,
            opened = false,
            tiles = MediaTiles + MeterTiles,
            beside = {
                text("cpu", "42%")
                text("ram", "7 GB")
            },
        )
        goFullScreen()
        val returning = composedFrames(GROW_FRAMES) { if (it == 0) onNodeWithContentDescription(CLOSE).tap() }
        val perFrame = (0 until GROW_FRAMES).map { returning.count("Exchange", it) }
        assertTrue(
            perFrame.sum() in 1..PHASE_CHANGES_ON_CLOSE,
            "only the viewed tile recomposes on the close, once for the viewer closing and once for its farewell ending: $perFrame",
        )
    }

    @Test
    fun aClipClosedBackIntoItsTileGoesOnFromTheViewersFrame() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.CLIPS, opened = false)
        onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
        settle()
        val firstFrame = still(ClipColors.first())
        onNodeWithContentDescription(CLOSE).tap()
        val restarted = (0 until RECORDED_FRAMES).filter {
            frame()
            onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().isEmpty() &&
                onRoot().captureToImage().toPixelMap().count(firstFrame) > MIN_SEEN_PIXELS
        }
        assertEquals(emptyList(), restarted, "the tile went back to the clip's first frame after the viewer closed")
        assertTrue(onRoot().captureToImage().toPixelMap().count(ClipColors.first()) > MIN_SEEN_PIXELS, "the tile does not show the frame the viewer left")
    }

    @Test
    fun aClipWatchedToItsEndAndClosedRestsOnItsLastFrameInsteadOfJumpingToItsStart() = runPhoneUiTest {
        cards = CardAmbient(coloredClips(endsAfter = BRIGHTENING_FRAMES))
        val clip = clipOf("clip_0", start + 1.hours, start - 1.hours / 60).toReel("clip_0.mp4")
        openSeries(listOf(clip), WidgetKind.CLIPS, opened = false)
        onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
        repeat(SETTLE_FRAMES * 3) { frame() }
        onNodeWithContentDescription(CLOSE).tap()
        val firstFrame = still(ClipColors.first())
        val landed = buildList {
            repeat(RECORDED_FRAMES + LANDING_FRAMES) {
                frame()
                if (!viewerUp()) add(onRoot().captureToImage().toPixelMap())
            }
        }
        assertEquals(
            emptyList(),
            landed.indices.filter {
                landed[it].count(firstFrame) > MIN_SEEN_PIXELS
            },
            "the tile jumped from the clip's last frame back to its start",
        )
        assertEquals(
            emptyList(),
            landed.indices.filter {
                landed[it].count(ClipColors.first()) <= MIN_SEEN_PIXELS
            },
            "the tile did not show the clip's last frame on these frames after landing",
        )
    }

    @Test
    fun aPausedClipClosedFromFullScreenDoesNotBringItsGlyphBackOnTheTile() = runPhoneUiTest {
        pausedClipTile()
        val close = traceFrames(RECORDED_FRAMES, tags = ChromeTags, pixels = true, probes = mapOf(VIEWER_UP to { if (viewerUp()) 1f else 0f })) {
            if (it == 0) onNodeWithContentDescription(CLOSE).tap()
        }
        val up = close.series.getValue(VIEWER_UP)
        val ink = close.glyphInk()
        assertEquals(
            emptyList(),
            ink.indices.filter {
                up[it] == 0f && ink[it] > MIN_CHROME_INK
            },
            "the paused glyph showed on the tile on these frames after the viewer was down, ink $ink",
        )
    }

    @Test
    fun aClipLeftMidPlayInATilelessViewerComesBackOnTheFrameItLeftInsteadOfItsFirstFrame() = runPhoneUiTest {
        openTileless(listOf(growingCornerClip()) + photos().take(1))
        repeat(PLAYED_BEFORE_LEAVING) { frame() }
        val full =
            onRoot().captureToImage().toPixelMap().let { it.boundsOf(QuadrantColors + QuadrantColors.map(::still))?.width }
                ?: throw AssertionError("the clip is not on screen")
        val left = cornerShare(full) ?: throw AssertionError("the clip is not on screen")
        assertTrue(left > GROWING_CORNER_FROM + QUADRANT_SLACK, "the clip did not play before it was left, corner $left")
        stepForward()
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), durationMillis = 200)
        }
        val corners = List(RECORDED_FRAMES) {
            frame()
            cornerShare(full)
        }
        assertEquals(
            emptyList(),
            corners.withIndex().filter { (_, share) ->
                share != null && share < left - QUADRANT_SLACK
            }.map { it.index },
            "the clip came back on an earlier frame than it left at $left: $corners",
        )
        val shown = corners.filterNotNull().dropWhile { it < left - QUADRANT_SLACK }
        assertEquals(
            emptyList(),
            shown.zipWithNext().filter { (a, b) ->
                b - a > GROWING_CORNER_STEP * 2 + QUADRANT_SLACK
            },
            "the clip skipped ahead when its video took over from the frame it left: $corners",
        )
    }

    @Test
    fun aClipThatEndedAndIsSteppedBackToComesInOnItsFirstFrameInsteadOfItsLastAndThenJumpingBack() = runPhoneUiTest {
        openTileless(listOf(growingCornerClip(endsAfter = PLAYED_BEFORE_LEAVING * 2)) + photos().take(1))
        repeat(PLAYED_BEFORE_LEAVING) { frame() }
        val full =
            onRoot().captureToImage().toPixelMap().let { it.boundsOf(QuadrantColors + QuadrantColors.map(::still))?.width }
                ?: throw AssertionError("the clip is not on screen")
        repeat(RECORDED_FRAMES) { frame() }
        assertEquals(null, cornerShare(full), "the ended clip did not step on to the photo")
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.2f, y), Offset(width * 0.8f, y), durationMillis = 200)
        }
        val corners = List(RECORDED_FRAMES) {
            frame()
            cornerShare(full)
        }
        val shown = corners.filterNotNull()
        assertTrue(shown.isNotEmpty() && shown.first() - shown.min() < QUADRANT_SLACK, "the clip came in on another frame than its first: $corners")
        assertEquals(
            emptyList(),
            shown.zipWithNext().filter { (a, b) ->
                abs(b - a) > GROWING_CORNER_STEP * 2 + QUADRANT_SLACK
            },
            "the clip jumped as it started again: $corners",
        )
    }

    @Test
    fun noNeighbourShowsBesideThePhotoStillGrowingUnderAHeldFinger() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val (_, held) = openFlightSwiped(open, swipe = true, frames = HELD_FLIGHT_FRAMES, movingFrames = HELD_AFTER_FRAMES, stepDp = HELD_STEP)
        val growing = (HELD_AFTER_FRAMES until held.size).filter { held[it].flying && held[it].photo?.right != held[it - 1].photo?.right }
        assertTrue(growing.size >= MIN_CAUGHT_FRAMES, "the photo stopped growing under the held finger: ${growing.size} frames")
        assertEquals(emptyList(), growing.filter { held[it].photo != null && held[it].neighbour != null }, "frames with a neighbour beside the flying photo")
    }

    @Test
    fun aPhoneViewerPhotoAtRestFillsTheScreenWidthWithNoBlackBandAtItsSides() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = null)
        goFullScreen()
        val map = onRoot().captureToImage().toPixelMap()
        val bounds = assertNotNull(map.photoBounds(runsOver = STRIP_THUMB_WIDTH), "no photo on screen")
        assertEquals(0, bounds.left, "a black band at the left of the photo")
        assertEquals(map.width, bounds.right, "a black band at the right of the photo")
        assertTrue(
            map[bounds.left, bounds.top].distanceTo(map[bounds.center.x, bounds.center.y]) >= CORNER_SQUARE_DISTANCE,
            "the photo corner is square at rest",
        )
    }

    @Test
    fun aPhotoDownloadedAfterCompositionCanBeTapped() = runPhoneUiTest {
        aDownloadedTileCanBeTapped(photos().first())
    }

    @Test
    fun aClipDownloadedAfterCompositionCanBeTapped() = runPhoneUiTest {
        aDownloadedTileCanBeTapped(clips().first())
    }

    @Test
    fun twoGridsOfOneCardNeverHoldTwoFullScreenViewers() = runPhoneUiTest {
        val (row, _) = openTwoGrids()
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null })
        settle()
        openViewer()
        var most = 0
        fun watch(frames: Int) = repeat(frames) {
            frame()
            most = maxOf(most, media?.opened?.count { it.phase.fullScreen } ?: 0)
        }
        watch(SETTLE_FRAMES)
        assertEquals(1, most, "the first grid is not in full screen")
        val spot = onNodeWithTag(DETAIL_GRID).fetchSemanticsNode().boundsInRoot.topLeft + Offset(TILE_PROBE, TILE_PROBE)
        onRoot().performTouchInput { click(spot) }
        watch(SETTLE_FRAMES)
        onRoot().performTouchInput { down(spot) }
        watch(LONG_PRESS_FRAMES)
        onRoot().performTouchInput { up() }
        watch(SETTLE_FRAMES)
        assertEquals(1, most, "two viewers of one card were in full screen at once")
    }

    @Test
    fun aRevealOnTheOtherGridWhileOneViewerIsFullScreenKeepsOneFullScreen() = runPhoneUiTest {
        val (row, detail) = openTwoGrids()
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null })
        settle()
        openViewer()
        settle()
        detail.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { detail.value = null })
        settle()
        assertEquals(1, media?.opened?.count { it.phase.fullScreen })
    }

    // Both tiles show the same photo; a shared key of the item alone kept them recomposing each other with no end.
    @Test
    fun aSecondViewerWaitingOnTheSameItemLetsTheScreenGoIdle() = runPhoneUiTest {
        val (row, detail) = openTwoGrids()
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null })
        settle()
        openViewer()
        settle()
        val screen = checkNotNull(media)
        val first = screen.opened.single { it.phase.fullScreen }
        detail.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { detail.value = null })
        repeat(OPEN_FRAMES) {
            if (first.phase == ViewerPhase.Closed) return@repeat
            frame()
        }
        val second = screen.opened.single { it !== first }
        assertEquals(ViewerPhase.Closed, first.phase, "the first viewer did not fly back for the second")
        assertTrue(second.phase is ViewerPhase.Opening, "the second viewer does not wait: ${second.phase}")
        waitForIdle()
        settle()
        assertTrue(second.phase.fullScreen, "the second viewer never flew in: ${second.phase}")
    }

    @Test
    fun aLingerClosesTheViewerAndLeavesTheGridClosed() = runPhoneUiTest {
        val end = CompletableDeferred<Unit>()
        val items = listOf(photos().first(), clips().first())
        cards = CardAmbient(FakeClipDecoder(endsOn = end, playhead = 5.seconds, length = 10.seconds))
        openSeries(items, WidgetKind.PHOTOS)
        stepForward()
        goFullScreen()
        val open = gridHeight
        end.complete(Unit)
        repeat(LINGER_WAIT_FRAMES) { frame() }
        val frames = List(LINGER_FRAMES) {
            frame()
            LingerFrame(viewerUp(), gridHeight)
        }
        assertTrue(frames.any { it.viewerUp } && !frames.last().viewerUp, "the linger never closed the viewer: $frames")
        assertEquals(emptyList(), frames.filter { it.height != open }, "the grid moved on the linger: $frames")
        assertFalse(showsDescription(CLOSE), "the grid stayed open after the linger")
    }

    @Test
    fun aBackWhileTheViewerOpensClosesItAndKeepsTheCard() = runPhoneUiTest {
        val (row, detail) = openTwoGrids()
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null })
        settle()
        val screen = assertNotNull(media)
        val first = screen.opened.single()
        detail.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { detail.value = null })
        var opening: MediaViewerState? = null
        repeat(OPEN_FRAMES) {
            if (opening == null) {
                frame()
                if (first.phase == ViewerPhase.Closed) opening = screen.opened.firstOrNull { it !== first && it.phase is ViewerPhase.Opening }
            }
        }
        val waiting = assertNotNull(opening, "the second viewer never waited in Opening")
        back.back()
        settle()
        assertEquals(ViewerPhase.Closed, waiting.phase, "the back did not close the opening viewer")
        assertEquals(0, cardBacks, "the back escaped to the card")
        assertFalse(viewerUp(), "the opening viewer stayed open")
        assertTrue(screen.opened.isEmpty(), "the grid kept its viewer after closing")
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null }, serial = 1)
        settle()
        assertTrue(viewerUp(), "the card could not reopen its tile")
    }

    @Test
    fun theLastItemExpiringWhileViewedClosesTheGrid() = runPhoneUiTest {
        val item = photos().last()
        val expired = mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        val state = elements { if (!expired.value) photo(item.photo) }
                        CardGrid(
                            MediaTiles.views(state),
                            GridKind.DETAIL,
                            item.file.takeUnless { expired.value },
                            null,
                            series = if (expired.value) null else TileSeries(listOf(item), emptySet()),
                        )
                    }
                }
            }
        }
        settle()
        openViewer()
        settle()
        assertTrue(viewerUp())
        expired.value = true
        settle()
        assertTrue(media?.opened?.isEmpty() == true, "the expired tile kept the grid's viewer")
        assertFalse(viewerUp(), "the last expired item stayed in full screen")
    }

    @Test
    fun aRevealOnTheOpenTileMarksTheRevealedItemOpened() = runPhoneUiTest {
        val reveal = openSeries(photos(), WidgetKind.PHOTOS)
        assertEquals(listOf("photo_0"), viewed)
        reveal.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { reveal.value = null }, serial = 1, item = "photo_2")
        settle()
        assertEquals(ViewerPhase.Open(2), assertNotNull(media).opened.single().phase)
        assertEquals(listOf("photo_0", "photo_2"), viewed, "the revealed item was shown without being marked opened")
    }

    @Test
    fun aRevealOnTheOpenTileShowsTheRevealedItem() = runPhoneUiTest {
        val reveal = openSeries(photos(), WidgetKind.PHOTOS)
        val before = capturedWithoutStrip()
        assertTrue(before.count(PhotoColors[0]) > MIN_SEEN_PIXELS, "the open tile does not show the first photo")
        reveal.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { reveal.value = null }, serial = 1, item = "photo_2")
        settle()
        assertTrue(showsDescription(CLOSE))
        val after = capturedWithoutStrip()
        assertTrue(after.count(PhotoColors[2]) > MIN_SEEN_PIXELS, "the revealed photo is not on screen: ${PhotoColors.map { after.count(it) }}")
        assertEquals(0, after.count(PhotoColors[0]), "the first photo is still on screen")
    }

    @Test
    fun aRevealWhileAnotherTileIsOpenKeepsTodaysOutcome() = runPhoneUiTest {
        val reveal = openSeries(photos(), WidgetKind.PHOTOS, opened = false, tiles = TwoPhotoTiles)
        onRoot().performTouchInput { click(Offset(width * 0.75f, height * 0.06f)) }
        settle()
        val open = gridHeight
        assertTrue(showsDescription(CLOSE), "the second tile did not open")
        reveal.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { reveal.value = null }, serial = 1, item = "photo_2")
        val heights = List(OPEN_FRAMES) {
            frame()
            gridHeight
        }
        settle()
        assertEquals(emptyList(), heights.filter { it != open }, "the open tile moved on the reveal: $heights")
        assertEquals(1, onAllNodesWithContentDescription(CLOSE).fetchSemanticsNodes().size)
        val image = capturedWithoutStrip()
        assertTrue(image.count(PhotoColors[0]) > MIN_SEEN_PIXELS, "the tile lost the photo it showed: ${PhotoColors.map { image.count(it) }}")
        assertEquals(0, image.count(PhotoColors[2]), "the revealed photo took the open tile")
    }

    @Test
    fun aTileOpenNeverMovesTheGridHeight() = runPhoneUiTest {
        val reveal = openSeries(photos() + clips(), WidgetKind.PHOTOS, opened = false, tiles = TwoPhotoTiles)
        val closed = gridHeight
        val heights = mutableListOf<Int>()
        fun watch() = repeat(SETTLE_FRAMES) {
            frame()
            heights += gridHeight
        }
        openViewer()
        watch()
        onNodeWithContentDescription(CLOSE).tap()
        watch()
        reveal.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { reveal.value = null }, serial = 1, item = "photo_1")
        watch()
        assertTrue(viewerUp(), "the reveal did not open the viewer")
        onNodeWithContentDescription(CLOSE).tap()
        watch()
        assertEquals(emptyList(), heights.filter { it != closed }, "the grid moved on an open or close")
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaFlickerGestureTest : MediaFlickerRig() {
    @Test
    fun theViewerControlsDoNotStayOnTheScreenWhileThePhotoIsPulledAway() = runPhoneUiTest {
        openTileless(photos())
        settle()
        val close = onNodeWithTag(VIEWER_CLOSE).fetchSemanticsNode().boundsInRoot.roundToIntRect()
        onRoot().performTouchInput { down(center) }
        frame()
        repeat(PULL_STEPS) { step ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, FULL_PULL_PX * (step + 1) / PULL_STEPS)) }
            frame()
        }
        val shot = onRoot().captureToImage().toPixelMap()
        val colors = (close.left until close.right).flatMap { x -> (close.top until close.bottom).map { y -> shot[x, y] } }.toSet()
        assertEquals(1, colors.size, "the close button is still drawn after the photo was pulled away: ${colors.size} colors")
    }

    @Test
    fun closingAPhotoTileAfterSteppingDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        stepForward()
        assertNoGlitch("close-after-steps-photo") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun aSlowDragLetGoEarlyReturnsToFullScreenWithNoJump() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        val rest = photoTop()
        dragDownAndHold(SHORT_DRAG)
        val tops = List(RECORDED_FRAMES) {
            frame()
            photoTop()
        }
        assertTrue(
            tops.filterNotNull().zipWithNext().all { (before, after) ->
                after <= before + FLIGHT_SLACK_PX
            },
            "the photo never moves away from its place on the way back: $tops",
        )
        assertEquals(rest, tops.last(), "the photo is back where it was")
        onNodeWithContentDescription(CLOSE).assertExists()
    }

    @Test
    fun closingAClipTileAfterSteppingDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        stepForward()
        assertNoGlitch("close-after-steps-clip") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun openingAPhotoTileDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        assertNoGlitch("open-photo") { openViewer() }
    }

    @Test
    fun aFullscreenClipPagesAndClosesWithoutBuildingAPlaybackRim() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        val built = rims.built
        stepForward()
        assertEquals(built, rims.built)
        onNodeWithTag(PLAYBACK_RIM_TAG).assertDoesNotExist()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        onNodeWithContentDescription(CLOSE).assertDoesNotExist()
    }

    @Test
    fun steppingThroughPhotosDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        assertNoGlitch("step-photo") { swipeAcross() }
    }

    @Test
    fun steppingThroughClipsDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        assertNoGlitch("step-clip") { swipeAcross() }
    }

    @Test
    fun steppingThroughPhotosInFullScreenDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        assertNoGlitch("fullscreen-step-photo") { swipeAcross() }
    }

    @Test
    fun steppingThroughClipsInFullScreenDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS, listLead = LIST_LEAD)
        goFullScreen()
        assertNoGlitch("fullscreen-step-clip") { swipeAcross() }
    }

    @Test
    fun steppingFromAPhotoToAClipInFullScreenDoesNotBlink() = runPhoneUiTest {
        openSeries(photos().take(1) + clips().take(1), WidgetKind.PHOTOS)
        goFullScreen()
        assertNoGlitch("fullscreen-photo-to-clip") { swipeAcross() }
    }

    @Test
    fun aDragWhileTheViewerFliesOpenMovesThePhotoWithTheFingerFromItsFirstMove() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        goFullScreen()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        openViewer()
        repeat(MID_FLIGHT_FRAMES) { frame() }
        val alone = List(DRAG_FRAMES) {
            frame()
            photoBounds()?.center?.y
        }
        settle()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        openViewer()
        repeat(MID_FLIGHT_FRAMES) { frame() }
        assertTrue(media?.flying == true, "the viewer is not flying open")
        var slop = 0f
        var step = 0f
        onRoot().performTouchInput {
            down(center)
            slop = viewConfiguration.touchSlop
            step = FLIGHT_DRAG_STEP.toPx()
        }
        val lags = buildList {
            repeat(DRAG_FRAMES) { index ->
                val travel = step * (index + 1)
                onRoot().performTouchInput { moveTo(center + Offset(0f, travel), delayMillis = 0L) }
                frame()
                val middle = photoBounds()?.center?.y
                val free = alone[index]
                if (middle != null && free != null && travel > slop) {
                    val lag = travel - slop - (middle - free)
                    if (abs(lag) > FLIGHT_SLACK_PX) add("frame $index: finger pulled ${(travel - slop).toInt()} px, photo ${middle - free} px")
                }
            }
        }
        onRoot().performTouchInput { up() }
        assertEquals(emptyList(), lags, "the photo flying open lags behind the finger")
    }

    @Test
    fun aPhotoDraggedAwayWhileFlyingOpenLeavesFromWhereTheFingerHeldIt() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        openViewer()
        repeat(MID_FLIGHT_FRAMES) { frame() }
        assertTrue(media?.flying == true, "the viewer is not flying open")
        onRoot().performTouchInput { down(center) }
        repeat(MID_FLIGHT_FRAMES) { index ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, FLING_STEP.toPx() * (index + 1)), delayMillis = FRAME_MS.toLong()) }
            frame()
        }
        assertTrue(media?.shown?.flight?.stage == FlightStage.Opening, "the drag outlasted the open flight")
        val held = photoTop() ?: throw AssertionError("no photo under the finger")
        onRoot().performTouchInput { up() }
        val tops = List(RECORDED_FRAMES) {
            frame()
            photoTop()
        }
        assertTrue(media?.opened?.none { it.phase.showing } == true, "the fling did not close the viewer")
        val first = tops.first() ?: throw AssertionError("the photo vanished on release")
        assertTrue(first >= held - FLIGHT_SLACK_PX, "the photo jumped from $held to $first when the finger let it go: $tops")
    }

    @Test
    fun aReopenAsTheDragDownCloseLandsGrowsFromTheTileInsteadOfJumpingToWhereTheFingerHeldThePhoto() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false)
        val tile = onAllNodesWithContentDescription("Photo").fetchSemanticsNodes().first().boundsInRoot
        goFullScreen()
        val rest = photoBounds() ?: throw AssertionError("full screen shows no photo")
        val lowest = maxOf(tile.bottom.roundToInt(), rest.bottom) + FLIGHT_SLACK_PX
        dragDownAndHold(HELD_LOW)
        var waited = 0
        while (waited++ < SETTLE_FRAMES && (photoBounds()?.bottom ?: 0) > tile.bottom + FLIGHT_SLACK_PX * 2) frame()
        assertTrue(media?.flying == true, "the close flight landed before the reopen")
        onRoot().performTouchInput { click(tile.center) }
        val bottoms = List(DRAG_FRAMES) {
            frame()
            photoBounds()?.bottom
        }
        val jumps = bottoms.withIndex().filter { (_, bottom) -> bottom != null && bottom > lowest }
        assertEquals(emptyList(), jumps, "a reopen as the drag down close lands draws the photo below the tile and the full screen (bottom $lowest): $bottoms")
    }

    @Test
    fun aClipPagedToFromAPhotoAndClosedKeepsTheFrameItLandedOn() = runPhoneUiTest {
        openSeries(photos().take(1) + clips().take(1), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        repeat(SETTLE_FRAMES) { frame() }
        onNodeWithContentDescription(CLOSE).tap()
        val earlier = still(ClipColors.first())
        val landed = buildList {
            repeat(RECORDED_FRAMES + LANDING_FRAMES) {
                frame()
                if (!viewerUp()) add(onRoot().captureToImage().toPixelMap())
            }
        }
        assertTrue(landed.isNotEmpty(), "the viewer did not close")
        assertEquals(
            emptyList(),
            landed.indices.filter {
                landed[it].count(earlier) > MIN_SEEN_PIXELS
            },
            "the tile went back to the clip's first frame after landing",
        )
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaFlickerFullScreenTest : MediaFlickerRig() {
    @Test
    fun aSideSwipeInTheTailOfThePillOpenFlightIsIgnored() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val rest = firstPhotoRight() ?: throw AssertionError("the pill viewer shows no photo")
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        open.value = true
        repeat(LOOKS_LANDED_FRAMES) { frame() }
        assertTrue(media?.flying == true, "the open flight already ended")
        var slop = 0f
        var step = 0f
        onRoot().performTouchInput {
            down(center)
            slop = viewConfiguration.touchSlop
            step = SIDE_SWIPE_STEP.toPx()
        }
        repeat(DRAG_FRAMES * 2) { index ->
            onRoot().performTouchInput { moveTo(center - Offset(step * (index + 1), 0f), delayMillis = 0L) }
            frame()
        }
        val right = firstPhotoRight() ?: throw AssertionError("the photo vanished under the finger")
        val pulled = step * DRAG_FRAMES * 2 - slop
        onRoot().performTouchInput { up() }
        settle()
        assertTrue(
            abs(rest - right) <= FLIGHT_SLACK_PX * 2,
            "a side swipe ${pulled.toInt()} px long in the pill open flight moved the photo ${rest - right} px",
        )
        assertEquals(0, media?.shown?.pager?.settledPage, "a side swipe in the pill open flight paged the viewer")
    }

    @Test
    fun aPageSwipeDuringTheOpenFlightLeavesThePhotoOnThePathOfAPlainFlight() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val (_, still) = openFlightSwiped(open, swipe = false)
        val (slop, swiped) = openFlightSwiped(open, swipe = true)
        val caught = swiped.indices.filter { swiped[it].flying && swiped[it].travel > slop }
        assertTrue(caught.size >= MIN_CAUGHT_FRAMES, "the open flight ended before the swipe passed slop: ${caught.size} frames")
        caught.forEach { i ->
            val rest = still[i].photo ?: throw AssertionError("frame $i of the plain flight shows no photo")
            val moved = swiped[i].photo ?: throw AssertionError("frame $i of the swiped flight shows no photo")
            val pulled = swiped[i].travel - slop
            assertTrue(
                abs(rest.right - moved.right) <= FLIGHT_SLACK_PX * 2,
                "frame $i of the open flight: the finger is ${pulled.toInt()} px past slop and the photo moved ${rest.right - moved.right} px off the plain flight",
            )
        }
    }

    @Test
    fun aFastFlingStartedEarlyInTheOpenFlightBringsNoSecondPhotoIn() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val (_, flung) = openFlightSwiped(
            open,
            swipe = true,
            frames = SWIPED_FLIGHT_FRAMES + SETTLE_FRAMES,
            movingFrames = EARLY_FLING_FRAMES,
            stepDp = EARLY_FLING_STEP,
            flings = true,
        )
        assertTrue(flung.any { it.flying } && flung.any { !it.flying }, "the recording did not span the landing: flying ${flung.map { it.flying }}")
        val widths = flung.map { it.neighbour?.width }
        assertTrue(widths.all { it == null }, "a fling in the open flight brought a second photo in; its width per frame $widths")
    }

    @Test
    fun aPhotoFlungDownWhilePagingFliesAwayAtOnceInsteadOfFreezing() = runPhoneUiTest {
        openTileless(photos())
        settle()
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.8f, y), Offset(width * 0.2f, y), durationMillis = 60)
        }
        repeat(PAGING_FRAMES) { frame() }
        onRoot().performTouchInput { down(center) }
        repeat(MID_FLIGHT_FRAMES) { index ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, FLING_STEP.toPx() * (index + 1)), delayMillis = FRAME_MS.toLong()) }
            frame()
        }
        onRoot().performTouchInput { up() }
        val tops = List(RECORDED_FRAMES) {
            frame()
            photoTop()
        }
        val landed = tops.last()
        val leaving = tops.takeWhile { it != null && (landed == null || abs(it - landed) > FLIGHT_SLACK_PX) }
        var stood = 0
        var longest = 0
        leaving.zipWithNext().forEach { (a, b) ->
            stood = if (a == b) stood + 1 else 0
            longest = maxOf(longest, stood)
        }
        assertTrue(leaving.size > 1, "the flung photo never left: $tops")
        assertTrue(longest <= STILL_FRAMES_ALLOWED, "the photo flung down while paging stood still for $longest frames before it flew: $tops")
    }

    @Test
    fun goingFullScreenOnASteppedPhotoDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        stepForward()
        assertNoGlitch("enter-fullscreen-photo") { openViewer() }
    }

    @Test
    fun swipingFullScreenAwayOnASteppedPhotoDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        stepForward()
        goFullScreen()
        assertNoGlitch("swipe-fullscreen-away-photo") { swipeDown() }
    }

    @Test
    fun aFullScreenVisitOpensPagesAndIsDraggedAwayThroughThePhases() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        swipeDown()
        settle()
        val opened = phases.filterIsInstance<ViewerPhase.Open>()
        val first = opened.first().page
        assertEquals(listOf(first, first + 1), opened.map { it.page }, "phases: $phases")
        assertEquals(ViewerPhase.Paging(first, first + 1), phases[phases.indexOf(opened.last()) - 1], "phases: $phases")
        assertEquals(ViewerPhase.Closed, phases.last(), "phases: $phases")
    }

    @Test
    fun swipingFullScreenAwayAfterSteppingInFullScreenPhotoDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        assertNoGlitch("swipe-away-after-fullscreen-step-photo") { swipeDown() }
    }

    @Test
    fun swipingFullScreenAwayWhileTheFullScreenStepIsStillSpringingDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        swipeAcross()
        repeat(STEP_SPRING_FRAMES) { frame() }
        assertEquals(listOf("photo_0"), viewed, "the step landed before the dismiss started")
        assertNoGlitch("swipe-away-during-fullscreen-step-photo") { swipeDown() }
    }

    @Test
    fun swipingFullScreenAwayRightAfterAFullScreenStepOfAClipDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        goFullScreen()
        swipeAcross()
        assertNoGlitch("swipe-away-during-fullscreen-step-clip") { swipeDown() }
    }

    @Test
    fun inARightToLeftLayoutASwipeLeftMovesTheOpenPhotoAndTheNextOneTogether() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, direction = LayoutDirection.Rtl)
        onRoot().performTouchInput {
            down(Offset(width * 0.8f, height * 0.3f))
            repeat(6) { moveBy(Offset(-width * 0.05f, 0f)) }
        }
        settle()
        val held = capturedWithoutStrip()
        val open = held.meanX(PhotoColors[0])
        val next = held.meanX(PhotoColors[1])
        assertTrue(open != null && next != null && next > open, "the next photo comes in on the right of the open one: open at $open, next at $next")
        onRoot().performTouchInput { up() }
        settle()
        assertEquals(listOf("photo_0", "photo_1"), viewed)
    }

    @Test
    fun aFastFlingNeverShowsTheItemPastTheNext() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.9f, y), Offset(width * 0.1f, y), durationMillis = 30)
        }
        val recorded = List(RECORDED_FRAMES) {
            frame()
            capturedWithoutStrip()
        }
        val pastTheNext = recorded.indices.filter { recorded[it].count(PhotoColors[2]) > 0 }
        assertEquals(emptyList(), pastTheNext, "the photo after the next one showed on these frames")
        assertTrue(recorded.last().count(PhotoColors[1]) > 0, "the fling did not land on the next photo")
    }

    @Test
    fun swipingFullScreenAwayAfterSteppingInFullScreenClipDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        assertNoGlitch("swipe-away-after-fullscreen-step-clip") { swipeDown() }
    }

    @Test
    fun leavingFullScreenOnASteppedPhotoDoesNotGlitch() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        goFullScreen()
        assertNoGlitch("exit-fullscreen-photo") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun pagingAfterReopeningUsesTheFullscreenPager() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        stepForward()
        swipeDown()
        settle()
        openViewer()
        settle()
        stepForward()
        assertEquals("photo_2", viewed.last())
    }

    @Test
    fun swipingFullScreenAwayOnAClipDoesNotGlitch() = runPhoneUiTest {
        openSeries(clips(), WidgetKind.PHOTOS)
        stepForward()
        goFullScreen()
        assertNoGlitch("swipe-fullscreen-away-clip") { swipeDown() }
    }

    @Test
    fun theDetectorTellsGlitchesFromMotion() {
        val steady = solidMap(Color.Red)
        val backdrop = solidMap(Color.DarkGray)
        assertEquals(
            listOf(GlitchKind.FLASH),
            glitches(listOf(steady, steady, backdrop, backdrop, steady, steady)).map {
                it.kind
            },
            "two frames of backdrop between frames of the same picture",
        )
        assertEquals(
            listOf(GlitchKind.JUMP),
            glitches(listOf(steady, steady, steady, backdrop, backdrop, backdrop)).map {
                it.kind
            },
            "a cut between two still pictures",
        )
        val fade = List(12) { i -> solidMap(lerpColor(Color.Red, Color.Blue, i / 11f)) }
        assertEquals(emptyList(), glitches(fade), "a crossfade")
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaFlickerLightboxTest : MediaFlickerRig() {
    @Test
    fun aPhotoOpensIntoTheLightboxOnAWideWindowWithoutAFlash() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        assertNoGlitch("lightbox-open") { openViewer() }
        val photo = assertNotNull(onRoot().captureToImage().toPixelMap().photoBounds(), "the lightbox shows no photo")
        assertTrue(
            Lightbox.contains(photo.topLeft) && Lightbox.contains(IntOffset(photo.right - 1, photo.bottom - 1)),
            "the photo at $photo landed outside the lightbox $Lightbox",
        )
    }

    @Test
    fun theOpenFlightOnAWideWindowNeverGrowsPastTheLightbox() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        openViewer()
        val flight = List(RECORDED_FRAMES) {
            frame()
            onRoot().captureToImage().toPixelMap().photoBounds()
        }.filterNotNull()
        val oversized = flight.filter { it.width > Lightbox.width || it.height > Lightbox.height }
        assertEquals(emptyList(), oversized, "the flight went past the ${Lightbox.size} lightbox")
    }

    @Test
    fun aPhotoClosesFromTheLightboxIntoItsTileWithoutAFlash() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        assertNoGlitch("lightbox-close") { onNodeWithContentDescription(CLOSE).tap() }
    }

    @Test
    fun aClosingLightboxLeavesNoGreyBoxBehindAPhotoThatIsAlreadySmall() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        onNodeWithContentDescription(CLOSE).tap()
        val edge = Lightbox.centerLeft
        val boxShownAgainstScrim = buildList {
            repeat(RECORDED_FRAMES) {
                frame()
                val image = onRoot().captureToImage().toPixelMap()
                val photo = image.photoBounds()
                if (photo != null && photo.width < Lightbox.width / 2) {
                    add(image[edge.x + BOX_EDGE_PROBE, edge.y].luminance() to image[edge.x - BOX_EDGE_PROBE, edge.y].luminance())
                }
            }
        }
        assertTrue(boxShownAgainstScrim.isNotEmpty(), "no frame showed the photo at under half the lightbox")
        val greyBox = boxShownAgainstScrim.filter { (inside, outside) -> outside - inside > MAX_BOX_EDGE_CONTRAST }
        assertEquals(emptyList(), greyBox, "the lightbox box stayed visible against the scrim while the photo was under half its width")
    }

    @Test
    fun escapeClosesTheLightbox() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        assertNoGlitch("lightbox-escape") { onRoot().performKeyInput { pressKey(Key.Escape) } }
        settle()
        assertFalse(viewerUp(), "Escape left the lightbox open")
    }

    @Test
    fun aClickOnTheScrimOutsideTheLightboxClosesIt() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        assertNoGlitch("lightbox-scrim") { onRoot().performTouchInput { click(Offset(width - 40f, height / 2f)) } }
        settle()
        assertFalse(viewerUp(), "a click on the scrim left the lightbox open")
    }

    @Test
    fun aDragAcrossTheScrimDoesNotCloseTheLightbox() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        onRoot().performTouchInput { swipe(Offset(40f, height / 2f), Offset(width - 40f, height / 2f)) }
        settle()
        assertTrue(viewerUp(), "a drag that started and ended on the scrim closed the lightbox")
    }

    @Test
    fun aClickInsideTheLightboxKeepsItOpen() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        onRoot().performTouchInput { click(Offset(Lightbox.left + 8f, Lightbox.center.y.toFloat())) }
        settle()
        assertTrue(viewerUp(), "a click inside the lightbox closed it")
    }

    @Test
    fun arrowKeysPageThroughPhotosInTheLightbox() = runDesktopUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        settle()
        assertEquals("photo_1", viewed.last(), "the right arrow did not page forward")
        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        settle()
        assertEquals("photo_0", viewed.last(), "the left arrow did not page back")
        assertTrue(viewerUp(), "paging closed the lightbox")
    }

    @Test
    fun aNarrowDesktopWindowKeepsTheFullWindowViewer() = runSkikoComposeUiTest(NarrowDesktopWindow) {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = LANDSCAPE_CARD)
        goFullScreen()
        onRoot().performTouchInput { click(Offset(width - 20f, height / 2f)) }
        settle()
        assertTrue(viewerUp(), "a click beside the photo closed the full-window viewer")
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaFlickerFlightTest : MediaFlickerRig() {
    @Test
    fun aFlyingPhotoLeavesNoFilledSlotAboveIt() = runPhoneUiTest {
        val drawn = mutableMapOf<Long, Rect>()
        val images = mutableMapOf<Long, PixelMap>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) {
                for (i in 0 until samples.size) {
                    // Motion samples contain the bounds drawn in the previous frame.
                    samples.drawn[i]?.let { drawn[samples.frameNanos[i] / 1_000_000 - FRAME_MS] = it }
                }
            }
        }
        try {
            openSeries(photos(), WidgetKind.PHOTOS, opened = false, shape = TileShape.TILE_SHAPE_COOKIE, listLead = LIST_LEAD / 2)
            val source = onRoot().captureToImage().toPixelMap().photoBounds()!!
            val probe = IntOffset(source.center.x, source.top + 12)
            for (button in listOf(FULL_SCREEN, EXIT_FULL_SCREEN)) {
                if (button == FULL_SCREEN) openViewer() else onNodeWithContentDescription(CLOSE).tap()
                repeat(RECORDED_FRAMES) {
                    frame()
                    images[mainClock.currentTime] = onRoot().captureToImage().toPixelMap()
                }
                settle()
            }
            val exposed = images.filter { (time, _) -> drawn[time]?.top?.let { it > probe.y + 2 } == true }
            assertTrue(exposed.isNotEmpty(), "the flight never uncovered its source slot: drawn=$drawn imageTimes=${images.keys}")
            for ((time, map) in exposed) {
                val slot = map[probe.x, probe.y]
                val beside = map[1, probe.y]
                assertTrue(
                    abs(slot.luminance() - beside.luminance()) < 0.01f,
                    "frame $time: empty slot $slot differs from surrounding $beside at $probe, flight=${drawn[time]}",
                )
            }
        } finally {
            FrameMarks.motionLog = null
        }
    }

    @Test
    fun aFlyingCloverHasNoThinFrameAroundIt() = runPhoneUiTest { assertNoFrameAroundTheFlying(TileShape.TILE_SHAPE_CLOVER) }

    @Test
    fun aFlyingCookieHasNoThinFrameAroundIt() = runPhoneUiTest { assertNoFrameAroundTheFlying(TileShape.TILE_SHAPE_COOKIE) }

    private fun ComposeUiTest.assertNoFrameAroundTheFlying(shape: TileShape) {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, shape = shape, cardWidth = LANDSCAPE_CARD)
        val tile = photoBounds()!!
        openViewer()
        val flown = buildList {
            repeat(RECORDED_FRAMES) {
                frame()
                val map = onRoot().captureToImage().toPixelMap()
                map.photoBounds()?.takeIf { it.bottom > tile.bottom + FRAME_CLEAR_PX && it.width < map.width }?.let { add(map to it) }
            }
        }
        assertTrue(flown.isNotEmpty(), "the photo never flew clear of its tile")
        val framed = flown.flatMapIndexed { i, (map, photo) ->
            FrameRows.map { photo.bottom + it }.mapNotNull { y ->
                val tinted = (photo.left until photo.right).count { x ->
                    oklabDistance(map[x, y], map[x, photo.bottom + FRAME_CLEAR_PX]) > FRAME_TINT
                }
                if (tinted > photo.width / 2) "frame $i: row $y tinted on $tinted of ${photo.width} px under $photo" else null
            }
        }
        assertEquals(emptyList(), framed, "a line of the photo runs along the bounds of the flight")
    }

    @Test
    fun aPhotoLandingInItsTileFindsItsDrainingRimAlreadyAroundIt() = runPhoneUiTest {
        val (photo, landing) = lastFlightFrameAndTile(drawnAlpha = 1f)
        assertEquals(0, landing.changedIn(photo.rimAbove()), "the rim changes on the frame the flight lands")
    }

    @Test
    fun aPhotoLandingInAFadedCardDoesNotDimInstantly() = runPhoneUiTest {
        val (tile, landing) = lastFlightFrameAndTile(drawnAlpha = 0.5f)
        val inside = IntRect(tile.left + BADGE_CORNER_PX, tile.top + BADGE_CORNER_PX, tile.right - BADGE_CORNER_PX, tile.bottom - BADGE_CORNER_PX)
        assertEquals(0, landing.changedIn(inside), "the photo dims on the frame the flight lands")
    }

    @Test
    fun theUnseenRimOnAFadedCardKeepsItsColourWhenTheFlightLands() = runPhoneUiTest {
        val (photo, landing) = lastFlightFrameAndTile(drawnAlpha = 0.8f, expiresIn = 23.hours)
        assertEquals(0, landing.changedIn(photo.rimAbove(), slack = 2f / 255), "the faded rim changes colour at landing")
    }

    private fun IntRect.rimAbove() = IntRect(left, (top - RIM_BAND_PX).coerceAtLeast(0), right, top)

    @Test
    fun pagingAFullscreenPhotoUpdatesItsSourceOnlyOnLanding() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        val runs = composedFrames(RECORDED_FRAMES) { if (it == 0) swipeAcross() }
        assertTrue(runs.framesComposing("CardGrid").size <= 2, "the source grid recomposed beyond the settled item update: ${runs.framesComposing("CardGrid")}")
        assertEquals("photo_1", viewed.last())
    }

    @Test
    fun aViewerOpenAndItsCloseEachLogOneEpisodeOfTheFlightProgress() = runPhoneUiTest {
        val written = mutableListOf<List<Float>>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) written += samples.values.copyOf(samples.size).toList()
        }
        try {
            openSeries(photos(), WidgetKind.PHOTOS, opened = false)
            repeat(OPEN_FRAMES) { frame() }
            onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.12f)) }
            repeat(OPEN_FRAMES) {
                frame()
                if (it == 3) regridAt.value = start
            }
            settle()
            onNodeWithContentDescription(CLOSE).tap()
            repeat(OPEN_FRAMES) {
                frame()
                if (it == 3) regridAt.value = start + 1.seconds
            }
            settle()
        } finally {
            FrameMarks.motionLog = null
        }
        assertEquals(2, written.size, "the open and the close are not two logged episodes: ${written.map { it.size }}")
        val (open, close) = written
        assertTrue(open.first() < 0.5f && open.last() == 1f, "the open does not run from the row to rest: $open")
        assertTrue(close.first() > 0.5f && close.last() == 0f, "the close does not run from rest to the row: $close")
    }

    @Test
    fun aClipClosedMidPlayFromATilelessViewerStaysOnScreenThroughItsFlight() = runPhoneUiTest {
        openTileless(listOf(growingCornerClip()))
        repeat(PLAYED_BEFORE_LEAVING) { frame() }
        val decoder = cards.decoder as FakeClipDecoder
        val started = decoder.starts.size
        onNodeWithContentDescription(CLOSE).tap()
        val missing = (0 until RECORDED_FRAMES).filter {
            frame()
            onRoot().captureToImage().toPixelMap().boundsOf(QuadrantColors + QuadrantColors.map(::still)) == null
        }
        assertEquals(emptyList(), missing, "the clip vanished from its closing flight")
        assertEquals(started, decoder.starts.size, "the close started another player, which shows nothing until its first frame")
    }

    @Test
    fun noNeighbourSlidesInBesideTheFlyingPhotoDuringTheOpenFlight() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        val (_, swiped) = openFlightSwiped(open, swipe = true)
        val flying = swiped.indices.filter { swiped[it].flying }
        assertTrue(flying.size >= MIN_CAUGHT_FRAMES, "the open flight ended before the swipe: ${flying.size} frames")
        assertEquals(emptyList(), flying.filter { swiped[it].photo != null && swiped[it].neighbour != null }, "frames with a neighbour beside the flying photo")
    }

    @Test
    fun aFlingDuringTheOpenFlightIsIgnoredAndTheDragDownAfterItNeverDrawsTheNextPage() = runPhoneUiTest {
        val open = mutableStateOf(true)
        openTileless(photos(), open)
        settle()
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        open.value = true
        repeat(MID_FLIGHT_FRAMES) { frame() }
        val inks = mutableListOf<Float>()
        val targets = mutableListOf<Int?>()
        val log = mutableListOf<String>()
        fun record() {
            frame()
            val viewer = media?.opened?.firstOrNull { it.phase != ViewerPhase.Closed }
            val ink = if (viewer == null) 0f else capturedWithoutStrip().inkOf(PhotoColors[1])
            inks.add(ink)
            val pager = viewer?.pager
            targets.add(pager?.targetPage)
            log.add("ink $ink p ${viewer?.flight?.p} phase ${viewer?.phase} offset ${pager?.currentPageOffsetFraction} page ${pager?.currentPage}")
        }
        onRoot().performTouchInput { down(center) }
        repeat(EARLY_FLING_FRAMES) { i ->
            onRoot().performTouchInput { moveTo(center - Offset(EARLY_FLING_STEP.toPx() * (i + 1), 0f), delayMillis = 0L) }
            record()
        }
        onRoot().performTouchInput { up() }
        record()
        onRoot().performTouchInput { down(center) }
        repeat(DRAG_FRAMES) { i ->
            onRoot().performTouchInput { moveTo(center + Offset(0f, FLING_STEP.toPx() * (i + 1)), delayMillis = FRAME_MS.toLong()) }
            record()
        }
        onRoot().performTouchInput { up() }
        repeat(RECORDED_FRAMES) { record() }
        assertTrue(targets.all { it == null || it == 0 }, "a fling during the open flight paged the viewer: target page per frame $targets")
        val next = inks.indices.filter { inks[it] >= MIN_SEEN_PIXELS }
        assertEquals(emptyList(), next, "frames that draw the page the ignored fling headed to\n${log.joinToString("\n")}")
    }

    @Test
    fun aPhotoSteppedToInFullScreenIsTheOneThatFliesBackToTheTile() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        goFullScreen()
        stepForward()
        val full = capturedWithoutStrip()
        assertTrue(full.count(PhotoColors[1]) >= MIN_SEEN_PIXELS && full.count(PhotoColors[0]) < MIN_SEEN_PIXELS, "full screen shows the stepped photo")
        swipeDown()
        val flight = buildList {
            repeat(RECORDED_FRAMES) {
                frame()
                if (viewerUp()) add(capturedWithoutStrip())
            }
        }
        assertTrue(flight.size >= 3)
        assertEquals(
            emptyList(),
            flight.indices.filter {
                flight[it].count(PhotoColors[0]) >= MIN_SEEN_PIXELS
            },
            "the photo before the step showed on these frames",
        )
        assertTrue(flight.all { it.count(PhotoColors[1]) >= MIN_SEEN_PIXELS }, "the stepped photo left the screen on its way back")
        settle()
        val tile = onRoot().captureToImage().toPixelMap()
        assertTrue(tile.count(PhotoColors[1]) >= MIN_SEEN_PIXELS, "the closed tile keeps the photo it was closed on")
    }

    @Test
    fun aShapedTileKeepsItsShapeFromTheFrameThePhotoLandsFromFullScreen() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, shape = TileShape.TILE_SHAPE_CLOVER)
        goFullScreen()
        onNodeWithContentDescription(CLOSE).tap()
        val landing = buildList {
            repeat(RECORDED_FRAMES) {
                frame()
                if (!viewerUp()) add(onRoot().captureToImage().toPixelMap())
            }
        }
        assertTrue(landing.isNotEmpty(), "the flight never landed")
        val photo = landing.last().photoBounds() ?: throw AssertionError("the tile shows no photo after landing")
        val corner = (minOf(photo.width, photo.height) * CLOVER_CORNER).roundToInt()
        val square = landing.indices.filter { landing[it].photoPixelsInCorners(photo, corner) > 0 }
        assertEquals(emptyList(), square, "the photo filled the clover's corners on these frames after landing")
    }

    @Test(timeout = STRAY_FLIGHT_TIMEOUT_MS)
    fun aPhotoWhoseTileScrolledOutOfSightClosesInPlaceInsteadOfFlyingOffScreen() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, listLead = LIST_LEAD)
        goFullScreen()
        val strip = SIGHT_STRIP_PX
        val lead = with(density) { LIST_LEAD.toPx() }
        onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, lead + gridHeight - strip) }
        settle()
        val full = capturedWithoutStrip().photoBounds(strip * 2) ?: throw AssertionError("full screen shows no photo")
        onNodeWithContentDescription(CLOSE).tap()
        val centres = buildList {
            repeat(RECORDED_FRAMES) {
                frame()
                if (viewerUp()) capturedWithoutStrip().photoBounds(strip * 2)?.let { add(it.center.y) }
            }
        }
        val astray = centres.filter { abs(it - full.center.y) > FLIGHT_SLACK_PX }
        assertEquals(emptyList(), astray, "the photo left its full screen centre at y ${full.center.y} for a tile out of sight")
    }

    // A flight that starts off its source never lets the test settle, so without a timeout it hangs instead of failing.
    @Test(timeout = STRAY_FLIGHT_TIMEOUT_MS)
    fun aPhotoInAListFliesBackFromWhereFullScreenShowedIt() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, listLead = LIST_LEAD)
        goFullScreen()
        val full = onRoot().captureToImage().toPixelMap().photoBounds() ?: throw AssertionError("full screen shows no photo")
        onNodeWithContentDescription(CLOSE).tap()
        val flight = List(RECORDED_FRAMES) {
            frame()
            onRoot().captureToImage().toPixelMap().photoBounds()
        }
        val landed = flight.last() ?: throw AssertionError("the tile shows no photo after landing")
        val highest = minOf(full.top, landed.top) - FLIGHT_SLACK_PX
        val astray = flight.indices.filter { flight[it].let { photo -> photo == null || photo.top < highest } }
        assertEquals(emptyList(), astray, "the photo was off its way from full screen at y ${full.top} to the tile at y ${landed.top} on these frames")
    }

    @Test
    fun aWidePhotoFillsItsFlyingFrameInALandscapeWindow() = runSkikoComposeUiTest(LandscapeWindow) {
        assertMediaFillsItsFlyingFrame(bandedPhotos(16, 9), WidgetKind.PHOTOS)
    }

    @Test
    fun aTallPhotoFillsItsFlyingFrameInALandscapeWindow() = runSkikoComposeUiTest(LandscapeWindow) {
        assertMediaFillsItsFlyingFrame(bandedPhotos(9, 10), WidgetKind.PHOTOS)
    }

    @Test
    fun aWidePhotoFillsItsFlyingFrameOnAPhone() = runPhoneUiTest {
        assertMediaFillsItsFlyingFrame(bandedPhotos(16, 9), WidgetKind.PHOTOS, cardWidth = null)
    }

    @Test
    fun theFlightLogsTheRectsItDrew() = runPhoneUiTest {
        val logged = mutableListOf<Rect>()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) logged += samples.drawn.copyOf(samples.size).filterNotNull()
        }
        try {
            openSeries(bandedPhotos(16, 9), WidgetKind.PHOTOS, opened = false, cardWidth = null)
            val drawn = flightAfter(FULL_SCREEN).map { it.frame }
            settle()
            assertTrue(logged.distinct().size >= MOVING_FLIGHT_POSES, "logged rects $logged")
            val strays = logged.filter { rect -> drawn.none { it.near(rect) } }
            assertEquals(emptyList(), strays, "drawn frames $drawn")
        } finally {
            FrameMarks.motionLog = null
        }
    }

    @Test
    fun aPhotoTileFlyingToFullScreenAndBackKeepsTheTilesCornersWithoutAStep() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS, opened = false, cardWidth = null)
        val tileCorner = with(density) { RoundedTileRadius.toPx() }
        val screenCorner = with(density) { ScreenCorner.toPx() }
        val opening = cornersAfter(FULL_SCREEN)
        settle()
        val closing = cornersAfter(CLOSE)
        val faults = opening.cornerMoves("opening", tileCorner, screenCorner) + closing.cornerMoves("closing", screenCorner, tileCorner)
        assertEquals(emptyList(), faults, "opening $opening\nclosing $closing")
    }

    @Test
    fun aWideClipFillsItsFlyingFrameInALandscapeWindow() = runSkikoComposeUiTest(LandscapeWindow) {
        assertMediaFillsItsFlyingFrame(bandedClips(16, 9), WidgetKind.PHOTOS)
    }

    @Test
    fun aTileReopenedAsTheReturnFlightLandsCanCloseAgain() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        val screen = assertNotNull(media)
        val first = screen.opened.single()
        onNodeWithContentDescription(CLOSE).tap()
        repeat(RETURN_FRAMES) { if (screen.opened.isNotEmpty()) frame() }
        assertTrue(screen.opened.isEmpty(), "the first return flight did not land")
        openViewer()
        settle()
        assertTrue(viewerUp(), "the tile did not reopen at landing")
        assertTrue(screen.opened.single() !== first, "the new open reused the finished viewer watcher")
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        assertFalse(viewerUp(), "the reopened viewer did not close")
        assertTrue(screen.opened.isEmpty())
    }

    @Test
    fun aRotatedPhoneDuringTheReturnFlightDoesNotReopenTheViewer() = runPhoneUiTest {
        val rotation = freshRegistry()
        openSeries(photos(), WidgetKind.PHOTOS, rotation = rotation)
        val screen = assertNotNull(media)
        val viewer = screen.opened.single()
        onNodeWithContentDescription(CLOSE).tap()
        repeat(OPEN_FRAMES) { if (!screen.flying) frame() }
        assertTrue(viewer.phase is ViewerPhase.Closing, "the return flight is not under way: ${viewer.phase}")
        assertTrue(
            screen.flying,
            "the rotation must arrive before landing",
        )
        rotate(rotation)
        settle()
        assertFalse(viewerUp(), "the dismissed viewer reopened after rotation")
        assertFalse(showsDescription(CLOSE))
        assertTrue(media?.opened?.isEmpty() == true)
        openViewer()
        settle()
        assertTrue(viewerUp(), "the restored closed tile cannot be opened again")
    }

    @Test
    fun aRotatedPhoneShowsTheOpenTileAtRest() = runPhoneUiTest {
        val rotation = freshRegistry()
        openSeries(photos(), WidgetKind.PHOTOS, rotation = rotation)
        val open = gridHeight
        assertTrue(showsDescription(CLOSE))
        rotate(rotation)
        settle()
        assertTrue(showsDescription(CLOSE), "the restored tile is not open")
        assertTrue(viewerUp())
        assertEquals(open, gridHeight)
    }

    @Test
    fun aRotatedPhoneDoesNotRegrowTheOpenTile() = runPhoneUiTest {
        val rotation = freshRegistry()
        openSeries(photos(), WidgetKind.PHOTOS, rotation = rotation)
        val open = gridHeight
        rotate(rotation)
        val heights = List(OPEN_FRAMES) {
            frame()
            gridHeight
        }
        assertEquals(emptyList(), heights.filter { it != open }, "the restored tile moved on its way to rest: $heights")
    }

    @Test
    fun aRotatedPhoneAfterPagingShowsThePagedItem() = runPhoneUiTest {
        val rotation = freshRegistry()
        openSeries(photos(), WidgetKind.PHOTOS, rotation = rotation)
        stepForward()
        assertEquals("photo_1", viewed.last())
        rotate(rotation)
        settle()
        assertTrue(showsDescription(CLOSE), "the restored tile is not open")
        val image = capturedWithoutStrip()
        assertTrue(image.count(PhotoColors[1]) > MIN_SEEN_PIXELS, "the paged photo is not on screen")
        assertEquals(0, image.count(PhotoColors[0]), "the first photo is back on screen")
        assertEquals("photo_1", viewed.last())
    }

    @Test
    fun aRotatedPhoneInFullScreenStaysInFullScreen() = runPhoneUiTest {
        val rotation = freshRegistry()
        openSeries(photos(), WidgetKind.PHOTOS, rotation = rotation)
        goFullScreen()
        stepForward()
        assertTrue(viewerUp())
        rotate(rotation)
        settle()
        assertTrue(viewerUp(), "the viewer was lost")
        assertTrue(media?.opened?.any { it.phase.fullScreen } == true)
        assertEquals("photo_1", viewed.last())
        onNodeWithContentDescription(CLOSE).tap()
        settle()
        assertFalse(viewerUp())
        assertFalse(showsDescription(CLOSE), "the viewer stayed open")
    }

    @Test
    fun aSecondViewerFliesInWhileTheFirstReturns() = runPhoneUiTest {
        val (row, detail) = openTwoGrids()
        row.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { row.value = null })
        settle()
        openViewer()
        settle()
        val screen = checkNotNull(media)
        val first = screen.opened.single { it.phase.fullScreen }
        detail.value = Revealing(WidgetKind.PHOTOS, opens = true, onDone = { detail.value = null })
        val frames = List(SETTLE_FRAMES * 2) {
            frame()
            val second = screen.opened.firstOrNull { it !== first }
            ViewerTurn(first.phase, second?.phase, first.flight.stage != FlightStage.AtOrigin)
        }
        val secondIn = frames.indexOfFirst { it.second?.fullScreen == true }
        assertTrue(secondIn >= 0 && frames[secondIn].first is ViewerPhase.Closing, "the second viewer did not open while the first returned: $frames")
        assertTrue(frames.all { turn -> listOfNotNull(turn.first, turn.second).count { it.showing } <= 1 }, "two viewers were open at once: $frames")
        assertEquals(ViewerPhase.Closed, frames.last().first)
        assertTrue(frames.last().second?.fullScreen == true, "the second viewer never reached full screen: ${frames.last()}")
    }

    @Test
    fun aBackDuringTheReturnFlightKeepsTheCard() = runPhoneUiTest {
        openSeries(photos(), WidgetKind.PHOTOS)
        val screen = assertNotNull(media)
        val viewer = screen.opened.single()
        onNodeWithContentDescription(CLOSE).tap()
        repeat(OPEN_FRAMES) { if (!screen.flying) frame() }
        assertTrue(viewer.phase is ViewerPhase.Closing, "the return flight is not under way: ${viewer.phase}")
        assertTrue(screen.flying, "the back must arrive before landing")
        back.back()
        repeat(MID_FLIGHT_FRAMES) {
            frame()
            assertTrue(viewer in screen.opened, "the back dropped the source tile before the flight landed")
        }
        settle()
        assertEquals(0, cardBacks, "a back during the flight closed the card")
        assertFalse(viewerUp())
        assertTrue(screen.opened.isEmpty(), "the grid kept its viewer after landing")
    }

    @Test
    fun onClosingFiresBeforeTheFlightLands() = runPhoneUiTest {
        val items = photos()
        val shown = mutableStateOf(true)
        val closing = mutableListOf<Pair<String, Boolean>>()
        var dismissed = false
        mainClock.autoAdvance = false
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia cards) {
                MaterialTheme {
                    WithFullScreen(true) {
                        media = LocalMediaScreen.current
                        if (shown.value) {
                            HostedViewer(TileSeries(items, emptySet()), 0, Rect(0f, 0f, 100f, 100f), {}, {
                                dismissed = true
                                shown.value = false
                            }, onClosing = { closing += it.id to viewerUp() })
                        }
                    }
                }
            }
        }
        settle()
        val viewer = assertNotNull(media).opened.single()
        onNodeWithContentDescription(CLOSE).tap()
        repeat(OPEN_FRAMES) { if (closing.isEmpty()) frame() }
        assertEquals(listOf("photo_0" to true), closing, "onClosing must hand off the item during the return flight")
        assertTrue(viewer.phase is ViewerPhase.Closing, "the return flight is not under way: ${viewer.phase}")
        assertFalse(dismissed, "onDismiss fired before the flight landed")
        settle()
        assertTrue(dismissed)
        assertEquals(1, closing.size, "onClosing fired more than once")
    }
}

internal enum class GlitchKind { FLASH, JUMP }

internal class Glitch(val kind: GlitchKind, val from: Int, val to: Int, val cells: Int, val at: Offset) {
    override fun toString() = "${kind.name.lowercase()} on frames $from..$to over $cells cells from $at"
}

internal const val STEP_SPRING_FRAMES = 6

@Composable
@Suppress("ktlint:compose:content-slot-reused")
internal fun WithFullScreen(on: Boolean, content: @Composable () -> Unit) {
    if (!on) return content()
    MediaScreenLayout { content() }
}

@Composable
@Suppress("ktlint:compose:content-slot-reused")
private fun Hosted(rotates: Boolean, registry: SaveableStateRegistry?, content: @Composable () -> Unit) {
    if (!rotates) return content()
    registry?.let { CompositionLocalProvider(LocalSaveableStateRegistry provides it, content = content) }
}

private const val GLITCH_CELL = 8
private const val MOVING_FLIGHT_POSES = 3
private const val GLITCH_DEPTH = 0.3f
private const val STEADY = 0.08f
private const val FLASH_WINDOW = 10
private const val FLASH_MIN_CELLS = 24
private const val JUMP_MIN_CELLS = 150
private const val JUMP_CALM_SHARE = 4

// A flash: a steady cell moves away by GLITCH_DEPTH and is back and steady again within FLASH_WINDOW frames.
// A jump: in one frame a large area changes by GLITCH_DEPTH while the frames on both sides barely move, a cut where motion was due.
internal fun glitches(recorded: List<PixelMap>): List<Glitch> {
    val means = recorded.map(::cellMeans)
    val columns = (recorded.first().width + GLITCH_CELL - 1) / GLITCH_CELL
    fun at(cell: Int) = Offset((cell % columns * GLITCH_CELL).toFloat(), (cell / columns * GLITCH_CELL).toFloat())
    val flashes = flashes(means)
    val jumps = jumps(means).filterKeys { frame -> flashes.keys.none { frame in it } }
    return (
        flashes.map { (span, cells) -> Glitch(GlitchKind.FLASH, span.first, span.last, cells.size, at(cells.first())) } +
            jumps.map { (frame, cells) -> Glitch(GlitchKind.JUMP, frame - 1, frame, cells.size, at(cells.first())) }
        ).sortedBy { it.from }
}

private fun flashes(means: List<Array<FloatArray>>): Map<IntRange, List<Int>> {
    val found = mutableMapOf<IntRange, MutableList<Int>>()
    fun steady(cell: Int, frame: Int) = distance(means[frame][cell], means[frame + 1][cell]) < STEADY
    for (cell in means.first().indices) {
        var from = 1
        while (from < means.size - 2) {
            var deepest = 0f
            var back = -1
            if (steady(cell, from - 1)) {
                for (to in from + 1..minOf(from + FLASH_WINDOW, means.size - 2)) {
                    val away = distance(means[from][cell], means[to][cell])
                    if (away < STEADY && deepest > GLITCH_DEPTH && steady(cell, to)) {
                        back = to
                        break
                    }
                    deepest = maxOf(deepest, away)
                }
            }
            if (back < 0) {
                from++
                continue
            }
            found.getOrPut(from..back) { mutableListOf() } += cell
            from = back
        }
    }
    return found.filterValues { it.size >= FLASH_MIN_CELLS }
}

private fun jumps(means: List<Array<FloatArray>>): Map<Int, List<Int>> {
    val changed = List(means.size) { frame ->
        if (frame == 0) emptyList() else means.first().indices.filter { distance(means[frame - 1][it], means[frame][it]) > GLITCH_DEPTH }
    }
    return (1 until means.size).filter { frame ->
        val cut = changed[frame].size
        val around = maxOf(changed[frame - 1].size, changed.getOrNull(frame + 1)?.size ?: 0)
        cut >= JUMP_MIN_CELLS && around * JUMP_CALM_SHARE <= cut
    }.associateWith { changed[it] }
}

private fun cellMeans(map: PixelMap): Array<FloatArray> {
    val columns = (map.width + GLITCH_CELL - 1) / GLITCH_CELL
    val rows = (map.height + GLITCH_CELL - 1) / GLITCH_CELL
    return Array(columns * rows) { cell ->
        val left = cell % columns * GLITCH_CELL
        val top = cell / columns * GLITCH_CELL
        var red = 0f
        var green = 0f
        var blue = 0f
        var count = 0
        for (x in left until minOf(left + GLITCH_CELL, map.width)) {
            for (y in top until minOf(top + GLITCH_CELL, map.height)) {
                val pixel = map[x, y]
                red += pixel.red * pixel.alpha
                green += pixel.green * pixel.alpha
                blue += pixel.blue * pixel.alpha
                count++
            }
        }
        floatArrayOf(red / count, green / count, blue / count)
    }
}

private fun distance(a: FloatArray, b: FloatArray) = maxOf(abs(a[0] - b[0]), abs(a[1] - b[1]), abs(a[2] - b[2]))
