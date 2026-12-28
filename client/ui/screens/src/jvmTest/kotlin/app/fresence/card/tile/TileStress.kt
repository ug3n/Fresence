package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.media.LocalWindowVisible
import app.fresence.ui.app.ColdCache
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal const val STRESS_FRAME_MS = 16L
internal const val STRESS_DENSITY = 2.75f
private const val REST_MS = 2400L
private val LaneGap = 8.dp
private val BarMargin = 6.dp
private val StressTimeout = 5.minutes
private val Backdrop = Color(0xFF0E0E11)
private val StressNow = Instant.parse("2026-10-03T12:00:00Z")

// One value of a timeline. A `still` step changes only what the contract lets it change (a pause moves the bar, a value undone inside the hold nothing), so the control lane
// skips it and every other pixel has to match the lane that took it.
internal class StressStep<V>(val t: Long, val label: String, val value: V, val still: Boolean = false)

internal class Lane(val bounds: Rect, val slots: Map<String, Rect>) {
    val bar: List<Rect> = listOf("progress", "duration").mapNotNull { slots[it]?.inflate(BarMargin.value) }
}

internal class Shot(val t: Long, val px: PixelMap, val lanes: List<Lane>) {
    val subject get() = lanes[0]
}

internal fun stressNow() = StressNow

internal fun <V> List<StressStep<V>>.controlValues(): List<V> = runningFold(first().value) { shown, step -> if (step.still) shown else step.value }.drop(1)

// Frames where a value has been shown long enough to settle, paired with that value.
internal fun <V> List<StressStep<V>>.restPoints(endMs: Long, settleMs: Long): List<Pair<Long, V>> =
    zipWithNext().filter { (a, b) -> b.t - a.t >= settleMs }.map { (a, b) -> b.t - STRESS_FRAME_MS to a.value } + ((endMs - STRESS_FRAME_MS) to last().value)

@OptIn(ExperimentalTestApi::class)
internal class StressStage<V>(
    private val tile: DpSize,
    private val cold: ColdCache,
    private val density: Float = STRESS_DENSITY,
    private val live: Boolean = false,
    private val content: @Composable (V) -> Unit,
) {
    private val sprites = CloudSprites(inline = true)

    private fun window(lanes: Int) = Size(
        ((tile.width.value * lanes) + LaneGap.value * (lanes + 1)) * density,
        (tile.height.value + LaneGap.value * 2) * density,
    )

    @Composable
    private fun Lanes(values: List<V>, moves: Boolean = true, size: DpSize = tile) {
        TileTime(StressNow) {
            MaterialTheme(fallbackColorScheme(true), typography = fresenceTypography()) {
                CompositionLocalProvider(LocalTileMotion provides moves, LocalLivePaused provides { !live }, LocalCloudSprites provides sprites) {
                    Row(Modifier.fillMaxSize().background(Backdrop).padding(LaneGap), Arrangement.spacedBy(LaneGap)) {
                        values.forEach { Box(Modifier.size(tile)) { Box(Modifier.size(size)) { content(it) } } }
                    }
                }
            }
        }
    }

    private fun laneBounds(index: Int, size: DpSize): Rect {
        val step = (tile.width.value + LaneGap.value) * density
        val left = LaneGap.value * density + index * step
        val top = LaneGap.value * density
        return Rect(left, top, left + size.width.value * density, top + size.height.value * density)
    }

    private fun ComposeUiTest.shot(t: Long, lanes: Int, image: ImageBitmap, size: DpSize = tile): Shot {
        val bounds = List(lanes) { laneBounds(it, size) }
        val slots = List(lanes) { HashMap<String, Rect>() }
        onAllNodes(SemanticsMatcher.keyIsDefined(TileSlot), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).forEach { node ->
            val lane = bounds.indexOfFirst { it.contains(node.boundsInRoot.center) }.takeIf { it >= 0 } ?: return@forEach
            val name = node.config[TileSlot]
            slots[lane][name] =
                slots[lane][name]?.let {
                    Rect(
                        minOf(it.left, node.boundsInRoot.left),
                        minOf(it.top, node.boundsInRoot.top),
                        maxOf(it.right, node.boundsInRoot.right),
                        maxOf(it.bottom, node.boundsInRoot.bottom),
                    )
                }
                    ?: node.boundsInRoot
        }
        return Shot(t, image.toPixelMap(), List(lanes) { Lane(bounds[it], slots[it]) })
    }

    // Every value settled from a cold start, one lane each, in one window; `out` gets each lane as png.
    fun rest(values: List<V>, out: File? = null): Shot {
        cold.install()
        lateinit var shot: Shot
        runSkikoComposeUiTest(window(values.size), Density(density), testTimeout = StressTimeout) {
            mainClock.autoAdvance = false
            setContent { Lanes(values) }
            advance(REST_MS)
            val image = onRoot().captureToImage()
            shot = shot(REST_MS, values.size, image)
            out?.apply {
                deleteRecursively()
                mkdirs()
                shot.lanes.forEachIndexed { i, lane -> File(this, "%02d.png".format(i)).writeBytes(image.crop(lane.bounds)) }
            }
        }
        cold.release()
        return shot
    }

    private fun ComposeUiTest.advance(ms: Long) = repeat((ms / STRESS_FRAME_MS).toInt()) {
        cold.frames.value += 1
        mainClock.advanceTimeBy(STRESS_FRAME_MS)
    }

    // Plays the steps in a subject lane and a control lane that skips the still steps, one 16 ms frame at a time; `frames` gets the subject lane of every frame as png.
    // `stalls` maps the time of a frame to how many ms late it comes, as after a freeze or a stay in the background.
    // In `hidden` the window is out of sight: tile motion is off, as on another workspace.
    // `sizeAt` is the size of the tile in a frame, up to the size of the stage.
    fun play(
        steps: List<StressStep<V>>,
        endMs: Long,
        frames: File?,
        control: List<V> = steps.controlValues(),
        stalls: Map<Long, Long> = emptyMap(),
        hidden: List<LongRange> = emptyList(),
        sizeAt: (Long) -> DpSize = { tile },
        check: (Shot) -> Unit,
    ) {
        cold.install()
        frames?.apply {
            deleteRecursively()
            mkdirs()
        }
        runSkikoComposeUiTest(window(2), Density(density), testTimeout = StressTimeout) {
            val shown = mutableStateOf(listOf(steps.first().value, control.first()))
            mainClock.autoAdvance = false
            val lateBy = mutableLongStateOf(0L)
            val seen = mutableStateOf(true)
            val size = mutableStateOf(sizeAt(0L))
            setContent {
                val late = lateBy.longValue
                SideEffect {
                    if (late > 0L) mainClock.scheduler.advanceTimeBy(late)
                    lateBy.longValue = 0L
                }
                CompositionLocalProvider(LocalWindowVisible provides seen.value) { Lanes(shown.value, seen.value, size.value) }
            }
            var next = 1
            var t = 0L
            var index = 0
            while (t <= endMs) {
                while (next < steps.size && steps[next].t <= t) {
                    shown.value = listOf(steps[next].value, control[next])
                    next++
                }
                seen.value = hidden.none { t in it }
                size.value = sizeAt(t)
                stalls[t]?.let { lateBy.longValue = it }
                cold.frames.value += 1
                mainClock.advanceTimeBy(STRESS_FRAME_MS)
                val image = onRoot().captureToImage()
                val shot = shot(t, 2, image, size.value)
                frames?.let { File(it, "%04d.png".format(index++)).writeBytes(image.crop(shot.subject.bounds)) }
                check(shot)
                t += STRESS_FRAME_MS
            }
        }
        cold.release()
    }
}

private fun ImageBitmap.crop(bounds: Rect): ByteArray {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    val w = bounds.width.roundToInt()
    val h = bounds.height.roundToInt()
    return Surface.makeRasterN32Premul(w, h).use { surface ->
        surface.canvas.drawImage(image, -bounds.left, -bounds.top)
        surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
}

internal fun encodeClips(frames: File, out: File, name: String, marks: List<Pair<Long, String>>) {
    out.mkdirs()
    File(out, "$name.jsonl").writeText(
        marks.joinToString("\n", postfix = "\n") { (t, label) ->
            """{"t_ms": $t, "type": "mark", "label": "${label.replace("\"", "'")}"}"""
        },
    )
    listOf("" to 62.5, "-slow" to 31.25).forEach { (suffix, fps) ->
        ProcessBuilder(
            "ffmpeg", "-y", "-loglevel", "error", "-framerate", fps.toString(), "-i", "${frames.path}/%04d.png",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", File(out, "$name$suffix.mp4").path,
        ).inheritIO().start().waitFor()
    }
}

// Where a stress run writes its frames and clips: FRESENCE_STRESS_OUT, unset in a plain test run.
internal fun stressOut(): File? = System.getenv("FRESENCE_STRESS_OUT")?.let(::File)

internal fun checker(file: File, dark: Color, light: Color, squares: Int = 8): String {
    if (!file.exists()) {
        file.parentFile.mkdirs()
        val side = 512
        Surface.makeRasterN32Premul(side, side).use { surface ->
            val cell = side / squares.toFloat()
            for (y in 0 until squares) {
                for (x in 0 until squares) {
                    val paint = Paint().apply { color = (if ((x + y) % 2 == 0) dark else light).argb }
                    surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x * cell, y * cell, cell, cell), paint)
                }
            }
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
    return file.path
}

private val Color.argb: Int get() = (alpha * 255).roundToInt() shl 24 or ((red * 255).roundToInt() shl 16) or ((green * 255).roundToInt() shl 8) or
    (blue * 255).roundToInt()

internal fun PixelMap.luma(x: Int, y: Int): Float {
    val c = buffer[y * width + x]
    return (0.2126f * (c shr 16 and 0xFF) + 0.7152f * (c shr 8 and 0xFF) + 0.0722f * (c and 0xFF)) / 255f
}

internal fun PixelMap.argb(x: Int, y: Int): Int = buffer[y * width + x]

internal fun channelGap(a: Int, b: Int): Int =
    maxOf(abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)), abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)), abs((a and 0xFF) - (b and 0xFF)))

internal inline fun Rect.forEachPixel(px: PixelMap, block: (Int, Int) -> Unit) {
    val l = left.roundToInt().coerceIn(0, px.width)
    val t = top.roundToInt().coerceIn(0, px.height)
    val r = right.roundToInt().coerceIn(0, px.width)
    val b = bottom.roundToInt().coerceIn(0, px.height)
    for (y in t until b) for (x in l until r) block(x, y)
}

internal fun Rect.has(x: Int, y: Int) = contains(Offset(x + 0.5f, y + 0.5f))

internal fun Rect.hasRounded(x: Int, y: Int, radius: Float): Boolean {
    if (!has(x, y)) return false
    val dx = maxOf(left + radius - (x + 0.5f), x + 0.5f - (right - radius), 0f)
    val dy = maxOf(top + radius - (y + 0.5f), y + 0.5f - (bottom - radius), 0f)
    return dx * dx + dy * dy <= radius * radius
}

// Most frequent colour share of a region, a flat placeholder is near 1.
internal fun PixelMap.flatShare(region: Rect, minus: List<Rect>): Float {
    val counts = IntArray(1 shl 12)
    var n = 0
    region.forEachPixel(this) { x, y ->
        if (minus.none { it.has(x, y) }) {
            val c = argb(x, y)
            counts[(c shr 12 and 0xF00) or (c shr 8 and 0xF0) or (c shr 4 and 0xF)]++
            n++
        }
    }
    return if (n == 0) 0f else counts.max().toFloat() / n
}

// Lines of a frame contract: each named line passes or lists the frames that broke it.
internal class Contract(names: List<String>) {
    private val fails = LinkedHashMap<String, MutableList<Pair<Long, String>>>().apply { names.forEach { put(it, mutableListOf()) } }

    fun fail(name: String, t: Long, what: String) {
        fails.getValue(name) += t to what
    }

    val passed get() = fails.values.all { it.isEmpty() }

    fun report(title: String) = title + "\n" + fails.entries.joinToString("\n") { (name, list) ->
        if (list.isEmpty()) "  PASS $name" else "  RED  $name, ${list.size} frames: " + spans(list).take(REPORTED_SPANS).joinToString("; ")
    }

    private fun spans(list: List<Pair<Long, String>>): List<String> {
        val starts = list.indices.filter { it == 0 || list[it].first - list[it - 1].first > STRESS_FRAME_MS }
        return starts.mapIndexed { i, start ->
            val end = (starts.getOrNull(i + 1) ?: list.size) - 1
            val range = if (end == start) "${list[start].first}" else "${list[start].first}-${list[end].first}"
            "$range ms: ${list[start].second}"
        }
    }
}

private const val REPORTED_SPANS = 8

internal fun Rect.inflate(dp: Float): Rect = inflate(dp * STRESS_DENSITY)

internal val Float.dpPx get() = this * STRESS_DENSITY

internal val Rect.ix get() = left.roundToInt()
internal val Rect.iy get() = top.roundToInt()

internal fun repoRoot(): File = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
