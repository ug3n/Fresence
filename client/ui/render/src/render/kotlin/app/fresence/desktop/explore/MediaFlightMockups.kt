package app.fresence.desktop.explore

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.SizeClass
import app.fresence.desktop.VideoFrame
import app.fresence.desktop.audit.shown
import app.fresence.desktop.audit.tile
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.media.ClipDecoder
import app.fresence.model.CLIP_PREFIX
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.toWire
import app.fresence.ui.avatar.Avatar
import app.fresence.ui.model.Presence
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.TileShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.skia.Surface as SkiaSurface

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val START_NANOS = 2_000_000_000L
private const val SLOWDOWN = 3
private const val CARD_SIDE_DP = 16
private const val LIST_LEAD_DP = 140
private const val LIST_TAIL_DP = 1600
private const val PHOTO_SIDE = 400
private const val PRESS_MS = 60
private const val IN_FLIGHT_MS = 120
private val REOPEN_TAPS = listOf(3300, 3450, 3600, 3750, 3900)
private val TILE_CENTER_DP = Offset(103.5f, 227.5f)
private const val DRAG_AT = 1800
private const val DRAG_MS = 800
private const val HOLD_MS = 500
private const val FLIGHT_SLACK_DP = 2f
private const val COLOR_SLACK = 24
private const val MIN_SEEN_PIXELS = 400
private const val REST_DP = 0.5f
private const val ARRIVAL_DP = 10f
private const val GROW_STEP_DP = 0.5f
private const val SPEED_WINDOW_MS = 50
private const val FLICK_FROM_Y_DP = 420f
private const val TILE_LABEL = "Photo"
private const val FULL_LABEL = "Full screen"
private const val EXIT_LABEL = "Exit full screen"
private const val CLOSE_LABEL = "Close"
private const val CLIP_LABEL = "Clip"
private const val CLIP_FILE = "flight-clip.mp4"
private const val CLIP_FRAME_MS = 16L
private val ClipLength = 6.seconds
private const val SUMMARY = "media-flight/summary.txt"
private val Takes = listOf(
    "open-close",
    "clip-open-close",
    "close-interrupted",
    "dismiss-flick",
    "dismiss-flick-cookie",
    "open-close-cookie",
    "drag-cancel",
    "drag-release-past",
    "source-offscreen",
    "tap-view",
    "swipe-pages",
    "swipe-in-flight",
    "clip-swipe-in-flight",
)
private val PhotoColors = listOf(0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt())

private object SolidDecoder : ClipDecoder {
    private val frame = SkiaSurface.makeRasterN32Premul(PHOTO_SIDE, PHOTO_SIDE * 3 / 4).use { surface ->
        surface.canvas.clear(PhotoColors[0])
        surface.makeImageSnapshot().toComposeImageBitmap()
    }

    override fun firstFrame(file: String) = frame

    override suspend fun play(file: String, sound: Boolean, limit: Duration?, pausedAt: StateFlow<Duration?>, show: (ImageBitmap, Duration, Duration) -> Unit) {
        if (!sound) awaitCancellation()
        var at = pausedAt.value ?: Duration.ZERO
        while (at < ClipLength) {
            pausedAt.value?.let { at = it }
            show(frame, at, ClipLength)
            delay(CLIP_FRAME_MS)
            if (pausedAt.value == null) at += CLIP_FRAME_MS.milliseconds
        }
        awaitCancellation()
    }
}

private class Sample(val ms: Int, val left: Float, val top: Float, val right: Float, val bottom: Float, val dim: Float, val chrome: Float, val corner: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

private class Step(val from: Int, val to: Int, val act: FlightStage.(Int) -> Unit)

private class FlightStage(val scene: ImageComposeScene, val scope: CoroutineScope, val list: LazyListState) {
    var pressedAt: Offset? = null
    val notes = mutableListOf<String>()
}

// HEAD of the media flight in a card on a phone: the real CardGrid photo tile, MediaScreenLayout and the viewer host, no re-drawing.
// Takes: `<take>.mp4`, `<take>-slow.mp4` (3x) and `<take>.txt` (ms, left, top, right, bottom of the photo in dp, scrim probe level); `summary.txt` has the curve numbers of every leg.
// Per leg: ms from the input to the first motion (lag), ms until the signal stays within 0.5 dp of its final value (rest), overshoot past the final value in dp, speed in dp/s when 10 dp remain (arrival), largest step between two frames in dp.
class MediaFlightMockups {
    init {
        useRenderImageLoader()
    }

    private var tileShape = TileShape.TILE_SHAPE_UNSPECIFIED

    private var clip = false
    private var clipAmongPhotos = false

    private fun clipOf() = fresence.content.v1.Clip(
        media_id = "clip_0".encodeUtf8(),
        key = "fixture-key".encodeUtf8(),
        expires_at = (DEMO_START + 1.hours).toWire(),
        thumbhash = okio.ByteString.EMPTY,
        posted_at = postedAt(PhotoColors.size - 1).toWire(),
    )

    private val photoDir = File(System.getProperty("java.io.tmpdir"), "media-flight-${ProcessHandle.current().pid()}").apply { mkdirs() }

    private fun photoFiles() = PhotoColors.mapIndexed { i, color ->
        File(photoDir, "photo_$i.jpg").also { file ->
            SkiaSurface.makeRasterN32Premul(PHOTO_SIDE, PHOTO_SIDE * 3 / 4).use { surface ->
                surface.canvas.clear(color)
                file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
            }
        }
    }

    private fun scene(files: List<File>, list: LazyListState, clock: SceneClock) =
        ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE), coroutineContext = clock) {
            val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
            val now = remember { mutableStateOf(DEMO_START) }
            CompositionLocalProvider(LocalNow provides now) {
                MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                    CompositionLocalProvider(
                        LocalContentColor provides scheme.onSurface,
                        app.fresence.uikit.theme.LocalDarkColorScheme provides scheme,
                        LocalRunner provides rememberRunner(rememberCoroutineScope()),
                        *LocalCardAmbient providesWithMedia if (clip) CardAmbient(SolidDecoder) else null,
                    ) {
                        MediaScreenLayout {
                            Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                                val shots = files.mapIndexed { i, file -> SeriesItem.Shot("photo_$i", photoOf(i), file.path) }
                                val reel = SeriesItem.Reel(ClipPost("clip_0", clipOf()), CLIP_FILE)
                                val items = when {
                                    clipAmongPhotos -> listOf(reel) + shots.drop(1)
                                    clip -> listOf(reel)
                                    else -> shots
                                }
                                val series = remember {
                                    val owner = PostRingEntry({ "Maya" }, { "Listening to music" }) { Avatar("Maya", Presence.Online, it) }
                                    TileSeries(items, emptySet(), onShare = {}, owner = owner)
                                }
                                val widget = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2), shape = tileShape)
                                val newest = if (clip) {
                                    Element(id = "${CLIP_PREFIX}clip_0", clip = clipOf())
                                } else {
                                    Element(id = "${PHOTO_PREFIX}photo_${files.size - 1}", photo = photoOf(files.size - 1))
                                }
                                val view = shown(widget, mapOf(newest.id to newest))
                                LazyColumn(Modifier.fillMaxSize().padding(horizontal = CARD_SIDE_DP.dp), state = list) {
                                    item { Spacer(Modifier.height(LIST_LEAD_DP.dp)) }
                                    item { CardGrid(listOf(view), GridKind.DETAIL, files.last().path, CLIP_FILE.takeIf { clip }, series = series) }
                                    item { Spacer(Modifier.height(LIST_TAIL_DP.dp)) }
                                }
                            }
                        }
                    }
                }
            }
        }

    private fun postedAt(i: Int) = DEMO_START - (PhotoColors.size - i).minutes * 10

    private fun photoOf(i: Int) = Photo(
        media_id = "photo_$i".encodeUtf8(),
        key = "fixture-key".encodeUtf8(),
        mime = PhotoMime.PHOTO_MIME_JPEG,
        width = 4,
        height = 3,
        expires_at = (DEMO_START + 1.hours).toWire(),
        posted_at = postedAt(i).toWire(),
    )

    private fun ImageComposeScene.center(label: String): Offset? =
        boundsOf { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }?.center

    private fun FlightStage.press(label: String, ms: Int) {
        val at = scene.center(label)
        if (at == null) notes += "missing $label at ${ms}ms" else scene.touch(PointerEventType.Press, at, ms)
        pressedAt = at
    }

    private fun FlightStage.lift(ms: Int) {
        pressedAt?.let { scene.touch(PointerEventType.Release, it, ms) }
        pressedAt = null
    }

    private fun tap(at: Int, label: String) = listOf(Step(at, at) { press(label, it) }, Step(at + PRESS_MS, at + PRESS_MS) { lift(it) })

    private fun tapAt(at: Int, spotDp: Offset) = listOf(
        Step(at, at) { scene.touch(PointerEventType.Press, spotDp * SCALE, it) },
        Step(at + PRESS_MS, at + PRESS_MS) { scene.touch(PointerEventType.Release, spotDp * SCALE, it) },
    )

    private fun drag(at: Int, dyDp: Float, dragMs: Int, holdMs: Int = 0): List<Step> {
        val from = Offset(WIDTH_DP / 2 * SCALE, FLICK_FROM_Y_DP * SCALE)
        fun pos(progress: Float) = from + Offset(0f, dyDp * SCALE * progress.coerceIn(0f, 1f))
        return listOf(
            Step(at, at) { scene.touch(PointerEventType.Press, from, it) },
            Step(at + 1, at + dragMs) { scene.touch(PointerEventType.Move, pos((it - at).toFloat() / dragMs), it) },
            Step(at + dragMs + holdMs + 1, at + dragMs + holdMs + 1) { scene.touch(PointerEventType.Release, pos(1f), it) },
        )
    }

    private fun scroll(at: Int, item: Int) = Step(at, at) { scope.launch { list.scrollToItem(item) } }

    private val openChain = tap(300, TILE_LABEL) + tap(1500, FULL_LABEL)

    private fun photoBounds(frame: VideoFrame): FloatArray? {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = -1
        var bottom = -1
        val bgra = frame.bgra
        for (y in 0 until frame.height) {
            var row = (y * frame.width) * 4
            for (x in 0 until frame.width) {
                val b = bgra[row].toInt() and 0xFF
                val g = bgra[row + 1].toInt() and 0xFF
                val r = bgra[row + 2].toInt() and 0xFF
                row += 4
                if (PhotoColors.any { near(it, r, g, b) }) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        if ((right - left + 1) * (bottom - top + 1) < MIN_SEEN_PIXELS) return null
        return floatArrayOf(left / SCALE, top / SCALE, (right + 1) / SCALE, (bottom + 1) / SCALE)
    }

    private fun near(color: Int, r: Int, g: Int, b: Int) =
        abs(((color shr 16) and 0xFF) - r) < COLOR_SLACK && abs(((color shr 8) and 0xFF) - g) < COLOR_SLACK && abs((color and 0xFF) - b) < COLOR_SLACK

    private fun dim(frame: VideoFrame): Float {
        val at = ((HEIGHT_DP - 8) * SCALE).toInt() * frame.width + (WIDTH_DP / 2 * SCALE).toInt()
        return (0..2).sumOf { frame.bgra[at * 4 + it].toInt() and 0xFF } / 3f
    }

    private fun chrome(frame: VideoFrame): Float = ((167 * SCALE).toInt() until (223 * SCALE).toInt()).maxOf { x ->
        val at = ((784 * SCALE).toInt() * frame.width + x) * 4
        val behind = ((800 * SCALE).toInt() * frame.width + x) * 4
        (0..2).maxOf {
            val background = frame.bgra[behind + it].toInt() and 0xFF
            ((frame.bgra[at + it].toInt() and 0xFF) - background).toFloat() / (255 - background).coerceAtLeast(1)
        }
    }.coerceIn(0f, 1f)

    private fun corner(frame: VideoFrame, box: FloatArray): Float {
        val y = ((box[1] + 1f) * SCALE).toInt()
        val left = (box[0] * SCALE).toInt()
        val right = (box[2] * SCALE).toInt()
        val first = (left until right).firstOrNull { x ->
            val at = (y * frame.width + x) * 4
            PhotoColors.any { near(it, frame.bgra[at + 2].toInt() and 0xFF, frame.bgra[at + 1].toInt() and 0xFF, frame.bgra[at].toInt() and 0xFF) }
        } ?: return Float.NaN
        return (first - left) / SCALE
    }

    private fun checkRelease(samples: List<Sample>, release: Int) {
        val window = samples.filter { it.ms in release - 51..release + 133 }
        check(window.size >= 10 && window.all { !it.width.isNaN() && !it.corner.isNaN() }) { "missing release frames" }
        check(window.first().chrome > 0.1f && window.last().chrome < window.first().chrome / 2) { "chrome fade was not exercised" }
        window.zipWithNext().forEach { (a, b) ->
            check(b.chrome <= a.chrome + 1f / 255) { "chrome alpha rose at ${b.ms}ms: ${a.chrome} -> ${b.chrome}" }
            check(b.width <= a.width + 0.5f) { "media widened at ${b.ms}ms: ${a.width} -> ${b.width}" }
            check(b.corner >= 8f) { "media corners squared at ${b.ms}ms: cut=${b.corner}dp" }
        }
        val steps = window.zipWithNext { a, b -> abs(b.width - a.width) }
        for (i in 1 until steps.lastIndex) {
            if (window[i + 1].ms > release + 50) break
            check(steps[i] <= maxOf(steps[i - 1], steps[i + 1]) + 1f) { "media width jumped at ${window[i + 1].ms}ms: steps=$steps" }
        }
    }

    private fun record(take: String, slowdown: Int, durationMs: Int, steps: List<Step>, trace: Boolean): Pair<List<Sample>, List<String>> {
        val job = Job()
        val files = photoFiles()
        val list = LazyListState()
        val clock = SceneClock()
        val samples = mutableListOf<Sample>()
        var notes = emptyList<String>()
        scene(files, list, clock).use { scene ->
            scene.settle(waitMs = 1500).close()
            val stage = FlightStage(scene, CoroutineScope(job), list)
            var lastMs = -1
            saveVideo(
                "media-flight/$take" + if (slowdown == 1) "" else "-slow",
                scene,
                durationMs,
                slowdown = slowdown,
                startNanos = START_NANOS,
                clock = clock,
                frame = { frame ->
                    if (trace) {
                        val box = photoBounds(frame)
                        samples += if (box == null) {
                            Sample(frame.ms, Float.NaN, Float.NaN, Float.NaN, Float.NaN, dim(frame), chrome(frame), Float.NaN)
                        } else {
                            Sample(frame.ms, box[0], box[1], box[2], box[3], dim(frame), chrome(frame), corner(frame, box))
                        }
                    }
                },
            ) { ms ->
                if (ms == lastMs) return@saveVideo
                steps.forEach { step ->
                    val fires = if (step.from == step.to) lastMs < step.from && ms >= step.from else ms in step.from..step.to
                    if (fires) step.act(stage, ms)
                }
                lastMs = ms
            }
            notes = stage.notes
        }
        job.cancel()
        return samples to notes
    }

    private class Leg(val name: String, val signal: String, val startMs: Int, val endMs: Int, val pick: (Sample) -> Float)

    private fun curve(samples: List<Sample>, leg: Leg): String {
        val window = samples.filter { it.ms in leg.startMs..leg.endMs && !leg.pick(it).isNaN() }
        if (window.size < 3) return "${leg.name} ${leg.signal} no samples"
        val start = leg.pick(window.first())
        val end = window.takeLast(5).map(leg.pick).average().toFloat()
        val sign = if (end >= start) 1f else -1f
        val lag = window.firstOrNull { abs(leg.pick(it) - start) > GROW_STEP_DP }?.ms?.minus(leg.startMs)
        val late = window.lastOrNull { abs(leg.pick(it) - end) > REST_DP }
        val rest = if (late == null) 0 else window.firstOrNull { it.ms > late.ms }?.ms?.minus(leg.startMs)
        val overshoot = window.maxOf { (leg.pick(it) - end) * sign }.let { if (it > 0f) it else 0f }
        val arrival = window.zipWithNext().firstOrNull { (a, b) ->
            abs(leg.pick(b) - end) <= ARRIVAL_DP && abs(leg.pick(a) - end) > ARRIVAL_DP || abs(leg.pick(a) - end) <= ARRIVAL_DP
        }
            ?.let { (a, b) -> abs(leg.pick(b) - leg.pick(a)) / (b.ms - a.ms) * 1000 }
        val step = window.zipWithNext().maxOf { (a, b) -> abs(leg.pick(b) - leg.pick(a)) }
        moves += Move("${leg.name} ${leg.signal}", overshoot, rest)
        val head = "${leg.name} ${leg.signal} ${"%.1f".format(start)}->${"%.1f".format(end)}dp"
        return "$head lag=${lag}ms rest=${rest}ms overshoot=${"%.2f".format(overshoot)}dp arrival=${arrival?.toInt()}dp/s maxStep=${"%.1f".format(step)}dp"
    }

    private fun speed(samples: List<Sample>, at: Int, pick: (Sample) -> Float): Float? {
        val after = samples.firstOrNull { it.ms >= at && !pick(it).isNaN() } ?: return null
        val before = samples.lastOrNull { it.ms <= at - SPEED_WINDOW_MS && !pick(it).isNaN() } ?: return null
        return (pick(after) - pick(before)) / (after.ms - before.ms) * 1000
    }

    private fun write(take: String, samples: List<Sample>, lines: List<String>) {
        val dir = File(System.getProperty("render.dir"), "media-flight")
        dir.mkdirs()
        File(dir, "$take.txt").writeText(
            samples.joinToString("\n") {
                "${it.ms} ${"%.1f".format(
                    it.left,
                )} ${"%.1f".format(
                    it.top,
                )} ${"%.1f".format(it.right)} ${"%.1f".format(it.bottom)} ${"%.0f".format(it.dim)} ${"%.3f".format(it.chrome)} ${"%.1f".format(it.corner)}"
            },
        )
        File(dir, "$take.summary").writeText(lines.joinToString("\n") { "$take $it" })
        val summaries = Takes.mapNotNull { File(dir, "$it.summary").takeIf(File::exists)?.readText() }
        File(System.getProperty("render.dir"), SUMMARY).writeText(summaries.joinToString("\n"))
    }

    private fun run(take: String, durationMs: Int, steps: List<Step>, release: Int? = null, summarise: (List<Sample>) -> List<String>) {
        val (samples, notes) = record(take, 1, durationMs, steps, trace = true)
        record(take, SLOWDOWN, durationMs, steps, trace = false)
        write(take, samples, summarise(samples) + notes.map { "note $it" })
        if (release != null) checkRelease(samples, release)
        moves.forEach { checkMove("$take ${it.name}", SizeClass.Large, it.overshoot, it.rest) }
    }

    private class Move(val name: String, val overshoot: Float, val rest: Int?)

    private val moves = mutableListOf<Move>()

    private val width = { s: Sample -> s.width }
    private val top = { s: Sample -> s.top }

    @Test
    fun openClose() = run("open-close", 6200, openChain + tap(3000, EXIT_LABEL) + tap(4300, CLOSE_LABEL)) { samples ->
        listOf(
            curve(samples, Leg("tile_open", "width", 300, 1400, width)),
            curve(samples, Leg("flight_open", "width", 1500, 2900, width)),
            curve(samples, Leg("flight_close", "width", 3000, 4200, width)),
            curve(samples, Leg("tile_close", "width", 4300, 6000, width)),
        )
    }

    @Test
    fun clipOpenClose() {
        clip = true
        run("clip-open-close", 4800, tap(300, CLIP_LABEL) + tap(2800, CLOSE_LABEL)) { samples ->
            listOf(
                curve(samples, Leg("clip_open", "width", 300, 2700, width)),
                curve(samples, Leg("clip_close", "width", 2800, 4700, width)),
            )
        }
    }

    @Test
    fun clipPausedFullScreen() {
        clip = true
        val steps = tap(300, CLIP_LABEL) + tap(1800, CLIP_LABEL) + tap(2600, FULL_LABEL) + tap(4400, EXIT_LABEL)
        record("clip-paused-full-screen", 1, 6400, steps, trace = false)
        record("clip-paused-full-screen", SLOWDOWN, 6400, steps, trace = false)
    }

    @Test
    fun closeInterrupted() = run("close-interrupted", 5000, openChain + tap(3000, EXIT_LABEL) + tap(3120, FULL_LABEL)) { samples ->
        val during = samples.filter { it.ms in 3120..4800 && !it.width.isNaN() }
        listOf(
            curve(samples, Leg("reopen", "width", 3120, 4900, width)),
            "reopen end width=${"%.1f".format(during.lastOrNull()?.width)}dp fullscreen=${WIDTH_DP}dp",
        )
    }

    @Test
    fun dragReleaseKeepsChromeAndMediaContinuous() {
        val (samples, notes) = record("drag-release-continuity", 1, 2400, tap(300, TILE_LABEL) + drag(1800, 220f, 100), trace = true)
        write("drag-release-continuity", samples, notes)
        checkRelease(samples, 1901)
    }

    @Test
    fun reopenAfterDragCloseGrowsFromTheTile() {
        val failures = REOPEN_TAPS.mapNotNull { reopenAt ->
            val take = "reopen-after-drag-$reopenAt"
            val steps = tap(300, TILE_LABEL) + drag(DRAG_AT, 350f, DRAG_MS, holdMs = HOLD_MS) + tapAt(reopenAt, TILE_CENTER_DP)
            val (samples, notes) = record(take, 1, reopenAt + 1500, steps, trace = true)
            write(take, samples, notes)
            val rest = samples.filter { it.ms in 1000..DRAG_AT && !it.bottom.isNaN() }.maxOf { it.bottom }
            val tile = samples.first { !it.bottom.isNaN() }.bottom
            val lowest = maxOf(rest, tile) + FLIGHT_SLACK_DP
            val low = samples.filter { it.ms >= reopenAt && !it.bottom.isNaN() && it.bottom > lowest }
            low.firstOrNull()?.let { "$take: photo below ${lowest}dp at ${it.ms}ms (bottom ${it.bottom}dp), tail ${low.take(6).map { s -> s.bottom }}" }
        }
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }

    @Test
    fun tapView() = run("tap-view", 3400, tap(300, TILE_LABEL) + drag(1800, 220f, 100), release = 1901) { samples ->
        listOf(
            curve(samples, Leg("tap_open", "width", 300, 1700, width)),
            curve(samples, Leg("tap_close", "width", 1901, 3300, width)),
        )
    }

    private fun swipe(at: Int, forward: Boolean): List<Step> {
        val from = Offset(WIDTH_DP * SCALE * if (forward) 0.85f else 0.15f, HEIGHT_DP * SCALE / 2)
        val to = Offset(WIDTH_DP * SCALE * if (forward) 0.15f else 0.85f, from.y)
        val duration = 260
        fun point(ms: Int) = androidx.compose.ui.geometry.lerp(from, to, ((ms - at).toFloat() / duration).coerceIn(0f, 1f))
        return listOf(
            Step(at, at) { scene.touch(PointerEventType.Press, from, it) },
            Step(at + 1, at + duration) { scene.touch(PointerEventType.Move, point(it), it) },
            Step(at + duration + 1, at + duration + 1) { scene.touch(PointerEventType.Release, to, it) },
        )
    }

    @Test
    fun swipePages() = run(
        "swipe-pages",
        5600,
        tap(300, TILE_LABEL) + swipe(1800, true) + swipe(2600, true) + swipe(3400, false) + drag(4200, 220f, 100),
        release = 4301,
    ) { emptyList() }

    private fun swipeInFlight(label: String) = tap(300, label) + swipe(300 + PRESS_MS + IN_FLIGHT_MS, true)

    @Test
    fun swipeInFlight() = run("swipe-in-flight", 2400, swipeInFlight(TILE_LABEL)) { emptyList() }

    @Test
    fun clipSwipeInFlight() {
        clip = true
        clipAmongPhotos = true
        run("clip-swipe-in-flight", 2400, swipeInFlight(CLIP_LABEL)) { emptyList() }
    }

    @Test
    fun dismissFlick() = run("dismiss-flick", 4200, openChain + drag(2800, 220f, 100)) { samples ->
        val release = 2800 + 100 + 1
        listOf(
            "release speed=${speed(samples, release, top)?.toInt()}dp/s",
            "after release speed=${speed(samples, release + 2 * 17 + SPEED_WINDOW_MS, top)?.toInt()}dp/s",
            curve(samples, Leg("dismiss_flick", "top", release, 4100, top)),
            curve(samples, Leg("dismiss_flick", "width", release, 4100, width)),
        )
    }

    @Test
    fun dismissFlickCookie() {
        tileShape = TileShape.TILE_SHAPE_COOKIE
        run("dismiss-flick-cookie", 4200, openChain + drag(2800, 220f, 100)) { samples ->
            listOf(curve(samples, Leg("dismiss_flick", "width", 2901, 4100, width)))
        }
    }

    @Test
    fun openCloseCookie() {
        tileShape = TileShape.TILE_SHAPE_COOKIE
        run("open-close-cookie", 6200, openChain + tap(3000, EXIT_LABEL) + tap(4300, CLOSE_LABEL)) { samples ->
            listOf(
                curve(samples, Leg("flight_open", "width", 1500, 2900, width)),
                curve(samples, Leg("flight_close", "width", 3000, 4200, width)),
            )
        }
    }

    @Test
    fun dragCancel() = run("drag-cancel", 4800, openChain + drag(2800, 60f, 700, holdMs = 200)) { samples ->
        val release = 2800 + 700 + 200 + 1
        listOf(
            "release speed=${speed(samples, release, top)?.toInt()}dp/s",
            curve(samples, Leg("drag_cancel", "top", release, 4700, top)),
        )
    }

    @Test
    fun dragReleasePast() = run("drag-release-past", 5000, openChain + drag(2800, 150f, 800)) { samples ->
        val release = 2800 + 800 + 1
        listOf(
            "release speed=${speed(samples, release, top)?.toInt()}dp/s",
            curve(samples, Leg("drag_release_past", "width", release, 4900, width)),
            curve(samples, Leg("drag_release_past", "top", release, 4900, top)),
        )
    }

    @Test
    fun sourceOffscreen() = run("source-offscreen", 5600, openChain + scroll(2800, 2) + tap(3600, EXIT_LABEL)) { samples ->
        val gone = samples.firstOrNull { it.ms > 2800 && it.width.isNaN() }?.ms
        listOf(
            "viewer gone ${gone?.minus(2800)}ms after the list scrolled the tile away at 2800ms, photo seen in ${samples.count {
                it.ms > 2800 && !it.width.isNaN()
            }} frames after",
            curve(samples, Leg("scroll_away", "width", 2800, 2850, width)),
        )
    }
}
