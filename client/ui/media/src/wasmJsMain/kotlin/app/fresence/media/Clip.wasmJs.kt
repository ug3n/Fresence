@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.media

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import app.fresence.uikit.awaitDrawn
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.js.Promise
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

private const val BYTES_PER_PIXEL = 4
private const val CUT_PREFIX = "#t="
private const val MUTED_FLAG = "&muted"
private val SeekTimeout = 3.seconds
private val SeekReportLimit = 1.seconds

// The frame loop grabs the seeked frame on the next frame and it is drawn on the one after.
private const val SEEK_DRAW_FRAMES = 2

// The browser cannot cheaply re-encode a clip recorded in it, so its cut travels in the URL as a media fragment and playback keeps to it.
class ClipSource(val url: String, val start: Double = 0.0, val end: Double? = null, val muted: Boolean = false)

fun cutClipUrl(url: String, start: Duration, end: Duration, muted: Boolean): String =
    "$url$CUT_PREFIX${start.toDouble(DurationUnit.SECONDS)},${end.toDouble(DurationUnit.SECONDS)}" + if (muted) MUTED_FLAG else ""

fun clipSource(file: String): ClipSource {
    val fragment = file.substringAfter(CUT_PREFIX, "").ifEmpty { return ClipSource(file) }
    val bounds = fragment.removeSuffix(MUTED_FLAG).split(',').map { it.toDoubleOrNull() }
    return ClipSource(file.substringBefore(CUT_PREFIX), bounds.getOrNull(0) ?: 0.0, bounds.getOrNull(1), fragment.endsWith(MUTED_FLAG))
}

private fun openVideo(src: String, muted: Boolean, loop: Boolean): JsAny = js(
    """(() => {
        const v = document.createElement('video');
        v.muted = muted;
        v.loop = loop;
        v.playsInline = true;
        v.preload = 'auto';
        v.src = src;
        return v;
    })()""",
)

// Without a fresh user gesture the browser refuses play() with sound; the clip then plays muted.
private fun play(video: JsAny): Unit = js("video.play().catch(() => { video.muted = true; return video.play(); }).catch(() => {})")

private fun pause(video: JsAny): Unit = js("video.pause()")

private fun mute(video: JsAny, muted: Boolean): Unit = js("video.muted = muted")

private fun seek(video: JsAny, seconds: Double): Unit = js("video.currentTime = seconds")

private fun seeked(video: JsAny, seconds: Double): Promise<JsBoolean> = js(
    """new Promise(resolve => {
        video.addEventListener('seeked', () => resolve(true), { once: true });
        video.addEventListener('error', () => resolve(false), { once: true });
        video.currentTime = seconds;
    })""",
)

private fun stopLooping(video: JsAny): Unit = js("video.loop = false")

private fun looping(video: JsAny): Boolean = js("video.loop")

private fun release(video: JsAny): Unit = js("(() => { video.pause(); video.removeAttribute('src'); video.load(); })()")

private fun hasFrame(video: JsAny): Boolean = js("video.readyState >= 2 && video.videoWidth > 0 && !video.seeking")

private fun settled(video: JsAny): Boolean = js("video.readyState >= 1 && !video.seeking")

private fun failed(video: JsAny): Boolean = js("video.error !== null")

private fun finished(video: JsAny): Boolean = js("video.ended")

private fun position(video: JsAny): Double = js("video.currentTime")

private fun length(video: JsAny): Double = js("isFinite(video.duration) ? video.duration : 0")

private fun sourceWidth(source: JsAny): Int = js("source.videoWidth ?? source.width")

private fun sourceHeight(source: JsAny): Int = js("source.videoHeight ?? source.height")

private fun loaded(video: JsAny): Promise<JsBoolean> = js(
    """new Promise(resolve => {
        if (video.readyState >= 2) resolve(true);
        video.addEventListener('loadeddata', () => resolve(true), { once: true });
        video.addEventListener('error', () => resolve(false), { once: true });
    })""",
)

private fun frameContext(): JsAny = js("new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true })")

private fun drawFrame(source: JsAny, context: JsAny, width: Int, height: Int, address: Int, skiko: JsAny): Unit = js(
    """(() => {
        const canvas = context.canvas;
        if (canvas.width !== width || canvas.height !== height) {
            canvas.width = width;
            canvas.height = height;
        }
        context.drawImage(source, 0, 0, width, height);
        new Uint8Array(skiko._.memory.buffer, address, width * height * 4).set(context.getImageData(0, 0, width, height).data);
    })()""",
)

private fun grabFrame(source: JsAny, context: JsAny, side: Int?): Bitmap? {
    val width = sourceWidth(source)
    val height = sourceHeight(source)
    if (width <= 0 || height <= 0) return null
    val size = coverSize(width, height, side) ?: IntSize(width, height)
    val bitmap = Bitmap()
    bitmap.allocPixels(ImageInfo(size.width, size.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL))
    val pixels = bitmap.peekPixels()
    if (pixels == null) {
        bitmap.close()
        return null
    }
    drawFrame(source, context, size.width, size.height, pixels.addr, loadedWasm)
    bitmap.notifyPixelsChanged()
    bitmap.setImmutable()
    return bitmap
}

fun canvasFrame(canvas: JsAny): ImageBitmap? = grabFrame(canvas, frameContext(), side = null)?.asComposeImageBitmap()

private class FrameSlot {
    var shown by mutableStateOf<ImageBitmap?>(null)
        private set
    private var current: Bitmap? = null
    private var previous: Bitmap? = null

    // The bitmap replaced one frame ago may still sit in the picture recorded for that frame.
    fun show(bitmap: Bitmap) {
        previous?.close()
        previous = current
        current = bitmap
        shown = bitmap.asComposeImageBitmap()
    }

    fun close() {
        previous?.close()
        current?.close()
    }
}

fun clipFrames(file: String, times: List<Duration>, side: Int?): Flow<ImageBitmap?> = flow {
    val video = openVideo(file, muted = true, loop = false)
    try {
        if (!loaded(video).await<JsBoolean>().toBoolean()) return@flow times.forEach { _ -> emit(null) }
        val context = frameContext()
        times.forEach { at ->
            @Suppress("ktlint:standard:max-line-length")
            val there =
                at <= Duration.ZERO ||
                    withTimeoutOrNull(SeekTimeout) { seeked(video, at.toDouble(DurationUnit.SECONDS)).await<JsBoolean>().toBoolean() } == true
            emit(if (there) grabFrame(video, context, side)?.asComposeImageBitmap() else null)
        }
    } finally {
        release(video)
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
fun CanvasView(canvas: JsAny, modifier: Modifier) {
    var side by remember { mutableStateOf(0) }
    val frames = remember(canvas) { FrameSlot() }
    DisposableEffect(frames) { onDispose { frames.close() } }
    LaunchedEffect(canvas) {
        val context = frameContext()
        while (true) {
            awaitDrawn()
            if (side > 0) grabFrame(canvas, context, side)?.let(frames::show)
        }
    }
    Spacer(
        modifier
            .onSizeChanged { side = max(it.width, it.height) }
            .clipToBounds()
            .drawBehind { frames.shown?.let { drawCropped(it) } },
    )
}

actual val ClipVideoSeeks: Boolean = true

actual val ClipVideoCovers: Boolean = false

actual fun playingLoop(players: MediaPlayers, file: String): LoopFrame? = null

@Composable
@Suppress("ktlint:compose:parameter-naming")
actual fun ClipVideo(
    file: String,
    sound: Boolean,
    limit: Duration?,
    onEnded: () -> Unit,
    modifier: Modifier,
    onProgress: ((position: Duration, length: Duration) -> Unit)?,
    pausedAt: Duration?,
    startAt: Duration,
    cover: ImageBitmap?,
    seek: SeekRequest?,
    onSeeked: OnSeeked?,
) = WebClipVideo(file, sound, limit, onEnded, modifier, onProgress, pausedAt, startAt, muted = false, request = seek, onSeeked = onSeeked)

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:compose:parameter-naming")
private fun WebClipVideo(
    file: String,
    sound: Boolean,
    limit: Duration?,
    onEnded: () -> Unit,
    modifier: Modifier,
    onProgress: ((position: Duration, length: Duration) -> Unit)?,
    heldAt: Duration?,
    startAt: Duration,
    muted: Boolean,
    onFailed: () -> Unit = onEnded,
    onFrame: () -> Unit = {},
    request: SeekRequest? = null,
    onSeeked: OnSeeked? = null,
) {
    val pausedAt = request?.at ?: heldAt
    val ended by rememberUpdatedState(onEnded)
    val failure by rememberUpdatedState(onFailed)
    val progressed by rememberUpdatedState(onProgress)
    val framed by rememberUpdatedState(onFrame)
    var side by remember { mutableStateOf(0) }
    val source = remember(file) { clipSource(file) }
    val video = remember(file, sound) {
        val from = source.start + startAt.toDouble(DurationUnit.SECONDS)
        openVideo(source.url, muted = !sound || source.muted, loop = !sound).also { if (from > 0) seek(it, from) }
    }
    val frames = remember(video) { FrameSlot() }
    DisposableEffect(video) {
        onDispose {
            release(video)
            frames.close()
        }
    }
    LaunchedEffect(video, muted) { if (sound && !source.muted) mute(video, muted) }
    LaunchedEffect(video, limit) {
        if (limit == null) return@LaunchedEffect
        delay(limit)
        stopLooping(video)
    }
    LaunchedEffect(video, pausedAt) {
        if (pausedAt == null) {
            play(video)
        } else {
            pause(video)
            if (request == null) seek(video, source.start + pausedAt.toDouble(DurationUnit.SECONDS))
        }
    }
    SeekReport(file, request, onSeeked, SeekReportLimit) { seeking ->
        pause(video)
        seeked(video, source.start + seeking.at.toDouble(DurationUnit.SECONDS)).await<JsBoolean>()
        awaitDrawn(SEEK_DRAW_FRAMES)
    }
    LaunchedEffect(video) {
        val context = frameContext()
        var drawnAt = -1.0
        var drawnSide = -1
        while (!failed(video) && !finished(video)) {
            awaitDrawn()
            val at = position(video)
            val passed = source.end != null && at >= source.end
            if (passed && !looping(video)) break
            if ((passed || at < source.start) && settled(video)) {
                seek(video, source.start)
                continue
            }
            if (side > 0 && hasFrame(video) && (at != drawnAt || side != drawnSide)) {
                grabFrame(video, context, side)?.let {
                    frames.show(it)
                    framed()
                }
                drawnAt = at
                drawnSide = side
            }
            val total = source.end ?: length(video)
            if (total > source.start) progressed?.invoke((at - source.start).seconds, (total - source.start).seconds)
        }
        pause(video)
        if (failed(video)) failure() else ended()
    }
    Spacer(
        modifier
            .onSizeChanged { side = max(it.width, it.height) }
            .clipToBounds()
            .drawBehind { frames.shown?.let { drawCropped(it) } },
    )
}

@Composable
actual fun PreparedClip(player: ClipPlayer) = Unit

@Composable
actual fun HeldClipVideo(player: ClipPlayer, playback: ClipPlayback, modifier: Modifier) = WebClipVideo(
    player.file, sound = true, limit = null, playback.onEnded, modifier, playback.onProgress,
    playback.pausedAt, playback.startAt, mediaHost().muted, playback.onFailed, onFrame = { player.frames++ }, playback.seek, playback.onSeeked,
)
