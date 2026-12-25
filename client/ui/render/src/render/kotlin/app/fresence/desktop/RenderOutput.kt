package app.fresence.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.use
import app.fresence.desktop.audit.isCut
import app.fresence.desktop.audit.textLayout
import app.fresence.uikit.theme.fallbackColorScheme
import coil3.SingletonImageLoader
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.awt.EventQueue
import java.io.File
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import androidx.compose.ui.geometry.Rect as Bounds

private val renderDir = File(System.getProperty("render.dir"))
private val mainUnsyncedDir = File(System.getProperty("render.unsynced"))

fun mainUnsynced(path: String) = File(mainUnsyncedDir, path)

private val renderImageLoaderInstalled = SingletonImageLoader.setSafe { renderImageLoader(it) }.also { requireRenderImageLoader() }

val RenderSeed = Color(0xFFE5006E)

val RenderSchemes: List<@Composable () -> ColorScheme> = listOf(
    { fallbackColorScheme(dark = true) },
    { fallbackColorScheme(dark = false) },
    { dynamicColorScheme(seedColor = RenderSeed, isDark = true) },
)

private const val MIN_TARGET_DP = 48f
private const val NANOS_PER_MS = 1_000_000L
private const val VIDEO_FPS = 60
private const val VIDEO_FRAME_NANOS = 1_000_000_000L / VIDEO_FPS
private const val SWIPE_STEPS = 8

private const val SceneFrameNanos = 50_000_000L
private const val SceneWarmFrames = 30
private const val SceneResourceWaitMs = 300L

fun ImageComposeScene.settle(frames: Int = SceneWarmFrames, waitMs: Long = SceneResourceWaitMs): Image {
    exact()
    repeat(frames) { render(it * SceneFrameNanos).close() }
    Thread.sleep(waitMs)
    return render(frames * SceneFrameNanos)
}

fun saveMockup(path: String, image: Image) {
    write(path, image.png())
}

private val sceneSurface = ImageComposeScene::class.java.getDeclaredField("surface").apply { isAccessible = true }

// ImageComposeScene draws on an 8-bit N32 surface, where a colour at partial alpha over itself rounds one level off at some alphas (131313 at 118 of 254). Frames of an exact scene are F16; bgra() and saveMockup convert them to 8 bits once.
fun ImageComposeScene.exact(): ImageComposeScene = apply {
    val current = sceneSurface.get(this) as Surface
    if (current.imageInfo.colorType == ColorType.RGBA_F16) return@apply
    sceneSurface.set(this, Surface.makeRaster(ImageInfo(current.width, current.height, ColorType.RGBA_F16, ColorAlphaType.PREMUL)))
    current.close()
}

private fun Image.eightBit(): Bitmap = Bitmap().also {
    it.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
    check(readPixels(it, 0, 0)) { "image has no readable pixels" }
}

fun Image.bgra(): ByteArray = eightBit().use { it.readPixels()!! }

class VideoFrame(val ms: Int, val width: Int, val height: Int, val bgra: ByteArray)

// `delay` inside a scene counts wall time, and a render runs slower than the clip it makes: pass this as the scene's coroutineContext and as `clock` of saveVideo so delays follow the recorded ms.
// `Delay.invokeOnTimeout` defaults to the wall-time DefaultDelay, so `withTimeout` needs its own override here. Compose's own effect dispatcher keeps that default.
@OptIn(InternalCoroutinesApi::class)
class SceneClock :
    CoroutineDispatcher(),
    Delay {
    private class Wake(val at: Long, val fire: () -> Unit)

    private val wakes = mutableListOf<Wake>()
    private var now = 0L

    override fun isDispatchNeeded(context: CoroutineContext) = false

    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val wake = wakeAfter(timeMillis) { continuation.resume(Unit) }
        continuation.invokeOnCancellation { synchronized(wakes) { wakes -= wake } }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        val wake = wakeAfter(timeMillis) { block.run() }
        return DisposableHandle { synchronized(wakes) { wakes -= wake } }
    }

    private fun wakeAfter(timeMillis: Long, fire: () -> Unit) = Wake(now + timeMillis, fire).also { synchronized(wakes) { wakes += it } }

    fun advanceTo(ms: Int) {
        while (true) {
            val due = synchronized(wakes) { wakes.filter { it.at <= ms }.minByOrNull { it.at }?.also { wakes -= it } } ?: break
            now = due.at
            due.fire()
        }
        now = ms.toLong()
    }
}

// Mean absolute RGB difference between consecutive frames inside `region` (px), 0..255: a pop shows as a spike between its neighbours.
class RegionTrace(private val region: IRect) {
    private var previous: ByteArray? = null
    val diffs = mutableListOf<Pair<Int, Float>>()

    fun add(frame: VideoFrame) {
        val now = ByteArray(region.width * region.height * 3)
        var at = 0
        for (y in region.top until region.bottom) {
            for (x in region.left until region.right) {
                val i = (y * frame.width + x) * 4
                for (c in 0..2) now[at++] = frame.bgra[i + c]
            }
        }
        previous?.let { before ->
            diffs += frame.ms to now.indices.sumOf { abs((now[it].toInt() and 0xFF) - (before[it].toInt() and 0xFF)) } / now.size.toFloat()
        }
        previous = now
    }

    fun peak(from: Int, to: Int): Pair<Int, Float>? = diffs.filter { it.first in from..to }.maxByOrNull { it.second }

    // The largest frame diff relative to the mean of its two neighbours, over diffs above `floor`.
    fun spike(from: Int, to: Int, floor: Float = 0.02f): Pair<Int, Float>? = diffs.filter { it.first in from..to }.windowed(3).filter { it[1].second > floor }
        .map { (a, b, c) -> b.first to b.second / ((a.second + c.second) / 2f).coerceAtLeast(floor / 2) }.maxByOrNull { it.second }

    fun write(path: String) = output(path, ".txt").writeText(diffs.joinToString("\n") { "${it.first} ${"%.4f".format(Locale.ROOT, it.second)}" })
}

fun ImageComposeScene.touch(type: PointerEventType, at: Offset, ms: Int) = sendPointerEvent(type, at, timeMillis = ms.toLong(), type = PointerType.Touch)

fun saveVideo(
    path: String,
    scene: ImageComposeScene,
    durationMs: Int,
    slowdown: Int = 1,
    realTime: Boolean = false,
    startNanos: Long = 0,
    clock: SceneClock? = null,
    frame: ((VideoFrame) -> Unit)? = null,
    step: (ms: Int) -> Unit = {},
) {
    val file = output(path, ".mp4")
    val video = System.getProperty("render.video", "true").toBooleanStrict()
    scene.exact()
    var ffmpeg: Process? = null
    val start = System.currentTimeMillis()
    repeat(durationMs * slowdown * VIDEO_FPS / 1000) { index ->
        val ms = index * 1000 / VIDEO_FPS / slowdown
        if (video && realTime) while (System.currentTimeMillis() - start < ms) Thread.sleep(1)
        val image = onUiThread {
            clock?.advanceTo(ms)
            step(ms)
            Snapshot.sendApplyNotifications()
            scene.render(startNanos + index * VIDEO_FRAME_NANOS / slowdown)
        }
        image.use {
            if (video || frame != null) {
                val pixels = image.bgra()
                frame?.invoke(VideoFrame(ms, image.width, image.height, pixels))
                if (video) {
                    val encoder = ffmpeg ?: startEncoder(file, image.width, image.height).also { ffmpeg = it }
                    encoder.outputStream.write(pixels)
                }
            }
        }
    }
    val encoder = ffmpeg ?: return
    encoder.outputStream.close()
    val log = encoder.inputStream.bufferedReader().readText()
    check(encoder.waitFor() == 0) { log }
}

private fun startEncoder(file: File, width: Int, height: Int): Process = ProcessBuilder(
    "ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", "${width}x$height", "-r", "$VIDEO_FPS", "-i", "-",
    "-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", "-c:v", "libx264", "-preset", "veryfast", "-threads", "2", "-pix_fmt", "yuv420p", "-crf", "18", file.absolutePath,
).redirectErrorStream(true).start()

fun saveLayout(path: String, scene: ImageComposeScene, density: Density) {
    val lines = scene.semanticsOwners.flatMap { owner ->
        owner.unmergedRootSemanticsNode.withDescendants().mapNotNull { it.describe(density.density) }.toList()
    }
    output(path, ".layout.txt").writeText((listOf("# density ${density.density}") + lines).joinToString("\n", postfix = "\n"))
}

fun ImageComposeScene.tapText(text: String): Boolean = tapFirst { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

fun ImageComposeScene.swipe(from: Offset, to: Offset, release: Boolean = true, betweenMoves: () -> Unit) {
    sendPointerEvent(PointerEventType.Press, from, type = PointerType.Touch)
    repeat(SWIPE_STEPS) { step ->
        sendPointerEvent(PointerEventType.Move, lerp(from, to, (step + 1f) / SWIPE_STEPS), type = PointerType.Touch)
        betweenMoves()
    }
    if (release) sendPointerEvent(PointerEventType.Release, to, type = PointerType.Touch)
}

fun <T> onUiThread(block: () -> T): T = if (EventQueue.isDispatchThread()) block() else runBlocking(Dispatchers.Main) { block() }

fun <T> ImageComposeScene.useOnUiThread(block: (ImageComposeScene) -> T): T = try {
    block(this)
} finally {
    onUiThread { close() }
}

fun ImageComposeScene.boundsOf(match: (SemanticsNode) -> Boolean): Bounds? =
    semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.withDescendants() }.firstOrNull { match(it) && !it.boundsInRoot.isEmpty }?.boundsInRoot

fun ImageComposeScene.boundsOfAll(match: (SemanticsNode) -> Boolean): List<Bounds> =
    semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.withDescendants() }
        .filter { match(it) && !it.boundsInRoot.isEmpty }.map { it.boundsInRoot }.toList()

private fun ImageComposeScene.tapFirst(pointer: PointerType = PointerType.Mouse, match: (SemanticsNode) -> Boolean): Boolean {
    val at = boundsOf(match)?.center ?: return false
    sendPointerEvent(PointerEventType.Press, at, type = pointer)
    sendPointerEvent(PointerEventType.Release, at, type = pointer)
    return true
}

internal fun SemanticsNode.withDescendants(): Sequence<SemanticsNode> = sequence {
    if (!layoutInfo.isPlaced) return@sequence
    yield(this@withDescendants)
    children.forEach { yieldAll(it.withDescendants()) }
}

private fun SemanticsNode.describe(density: Float): String? {
    val label = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
    val tag = config.getOrNull(SemanticsProperties.TestTag)
    val clickable = SemanticsActions.OnClick in config
    val bounds = boundsInRoot
    if (label == null && tag == null && !clickable || bounds.isEmpty) return null
    val parts = listOf(bounds.left, bounds.top, bounds.width, bounds.height).map { decimal(it / density) }.toMutableList()
    if (clickable) parts += if (minOf(bounds.width, bounds.height) / density < MIN_TARGET_DP) "click<48" else "click"
    textLayout()?.let { layout ->
        val size = layout.layoutInput.style.fontSize
        if (size.isSpecified) parts += "${decimal(size.value)}sp"
        parts += "${layout.lineCount}l"
        if (layout.isCut()) parts += "cut"
    }
    tag?.let { parts += "#$it" }
    label?.let { parts += "\"$it\"" }
    return parts.joinToString(" ")
}

enum class SizeClass(val maxOvershootDp: Float?) {
    Large(LARGE_OVERSHOOT_DP),
    Between(BETWEEN_OVERSHOOT_DP),
    Small(null),
}

fun sizeClass(widthDp: Float, heightDp: Float, windowWidthDp: Float, windowHeightDp: Float): SizeClass = when {
    widthDp > windowWidthDp / 2 || heightDp > windowHeightDp / 2 -> SizeClass.Large
    widthDp < SMALL_DP && heightDp < SMALL_DP -> SizeClass.Small
    else -> SizeClass.Between
}

fun moveProblem(size: SizeClass, overshootDp: Float, restMs: Int?): String? = when {
    restMs == null -> "never comes to rest"
    restMs > MAX_REST_MS -> "rests after ${restMs}ms, limit ${MAX_REST_MS}ms"
    size.maxOvershootDp != null && overshootDp > size.maxOvershootDp ->
        "overshoots ${"%.2f".format(Locale.ROOT, overshootDp)}dp, limit ${size.maxOvershootDp}dp for $size"
    else -> null
}

fun checkMove(name: String, size: SizeClass, overshootDp: Float, restMs: Int?) {
    moveProblem(size, overshootDp, restMs)?.let { error("$name $it") }
}

fun checkMoveFails(name: String, size: SizeClass, overshootDp: Float, restMs: Int?) {
    check(moveProblem(size, overshootDp, restMs) != null) { "$name passed the move check but is a deliberately bad spring" }
}

fun jumpCount(positions: List<Float?>, floorDp: Float = JUMP_FLOOR_DP, overNeighbours: Float = JUMP_OVER_NEIGHBOURS): Int {
    val steps = positions.zipWithNext { a, b -> if (a != null && b != null) abs(b - a) else null }
    return steps.indices.count { at ->
        val step = steps[at] ?: return@count false
        step > floorDp && step > overNeighbours * max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
    }
}

private const val JUMP_FLOOR_DP = 1f
private const val JUMP_OVER_NEIGHBOURS = 2f
private const val LARGE_OVERSHOOT_DP = 0.5f
private const val BETWEEN_OVERSHOOT_DP = 1f
private const val SMALL_DP = 96f
private const val MAX_REST_MS = 500

private fun decimal(value: Float) = "%.1f".format(Locale.ROOT, value).removeSuffix(".0")

private fun Image.png(): ByteArray = if (colorType == ColorType.RGBA_F16) {
    eightBit().use { Image.makeFromBitmap(it).use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.bytes } }
} else {
    encodeToData(EncodedImageFormat.PNG)!!.bytes
}

private fun write(path: String, png: ByteArray) = output(path, ".png").writeBytes(png)

private fun output(path: String, extension: String): File = File(renderDir, path + extension).apply { parentFile.mkdirs() }
