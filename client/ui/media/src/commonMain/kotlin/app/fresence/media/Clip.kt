@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:mutable-state-autoboxing")

package app.fresence.media

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.times
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlin.time.Duration

typealias LogError = (event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable?) -> Unit

val LocalLogError = staticCompositionLocalOf<LogError> { { _, _, _ -> } }
val LocalLogWarn = staticCompositionLocalOf<LogError> { { _, _, _ -> } }

const val CLIP_PLAYBACK_FAILED_EVENT = "ui_clip_playback_failed"

@Suppress("ktlint:standard:max-line-length")
fun LogError.clipPlaybackFailed(file: String, error: Throwable) = this(
    CLIP_PLAYBACK_FAILED_EVENT,
    arrayOf(
        "kind" to "clip",
        "file" to file.substringAfterLast('/').substringAfterLast('\\'),
    ),
    error,
)

@Composable
@Suppress("ktlint:compose:parameter-naming")
expect fun ClipVideo(
    file: String,
    sound: Boolean,
    limit: Duration?,
    onEnded: () -> Unit,
    modifier: Modifier = Modifier,
    onProgress: ((position: Duration, length: Duration) -> Unit)? = null,
    pausedAt: Duration? = null,
    startAt: Duration = Duration.ZERO,
    cover: ImageBitmap? = null,
    seek: SeekRequest? = null,
    onSeeked: OnSeeked? = null,
)

@Suppress("ktlint:standard:max-line-length")
class ClipPlayback(
    val onEnded: () -> Unit,
    val onFailed: () -> Unit,
    val onProgress: ((Duration, Duration) -> Unit)?,
    val pausedAt: Duration?,
    val startAt: Duration,
    val cover: ImageBitmap?,
    val seek: SeekRequest? = null,
    val onSeeked: OnSeeked? = null,
    val startsOnLoop: Boolean = false,
)

interface ClipEngine {
    fun release()
}

class ClipPlayer internal constructor(val file: String) {
    private var held: ClipEngine? by mutableStateOf(null)
    private val lease = Leases.acquire(Live.Player, this) {
        it.held?.release()
        it.held = null
    }

    // A view composed once more after its owner left can still build an engine; nobody would release it later.
    var engine: ClipEngine?
        get() = held
        set(value) {
            if (lease.isClosed) value?.release() else held = value
        }
    var frames by mutableIntStateOf(0)
    private val lending = Mutex()

    suspend fun lend(build: suspend () -> ClipEngine?): ClipEngine? = lending.withLock {
        if (held == null) engine = build()
        held
    }

    @Composable
    @Suppress("ktlint:compose:modifier-without-default-check")
    operator fun invoke(playback: ClipPlayback, modifier: Modifier) = HeldClipVideo(this, playback, modifier.testTag("clip_player"))

    fun release() = lease.close()
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
expect fun HeldClipVideo(player: ClipPlayer, playback: ClipPlayback, modifier: Modifier)

@Composable
expect fun PreparedClip(player: ClipPlayer)

class LoopFrame(val at: Duration?, val frame: ImageBitmap?)

expect fun playingLoop(players: MediaPlayers, file: String): LoopFrame?

expect val ClipVideoSeeks: Boolean

expect val ClipVideoCovers: Boolean

interface ClipDecoder {
    val playsOn: CoroutineContext? get() = null

    fun firstFrame(file: String): ImageBitmap?

    fun hasSound(file: String): Boolean = false

    fun prepare(file: String) {}

    suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?> = MutableStateFlow(null),
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    )

    // Skia scales a raster image at about 20 ns a pixel, so a frame upscaled on every draw costs a
    // full-screen viewer 70 ms; frames decoded at the size of [box] are drawn without scaling.
    suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        lastSeek: StateFlow<SeekRequest?>,
        muted: StateFlow<Boolean>,
        box: StateFlow<IntSize>,
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    ) = play(file, sound, limit, pausedAt, show)
}

fun coverSize(width: Int, height: Int, side: Int?): IntSize? {
    val shorter = minOf(width, height)
    if (side == null || shorter <= side) return null
    return IntSize(width * side / shorter, height * side / shorter)
}

class FrameCache<T : Any>(capacity: Int) {
    private class Entry<T>(val side: Int, val frame: T)

    private val entries = RecentCache<String, Entry<T>>(capacity)

    fun get(key: String, side: Int): T? = entries[key]?.takeIf { it.side >= side }?.frame

    fun put(key: String, side: Int, frame: T) {
        if ((entries[key]?.side ?: -1) > side) return
        entries[key] = Entry(side, frame)
    }

    fun clear() = entries.clear()
}

fun DrawScope.drawCropped(image: ImageBitmap) {
    val source = Size(image.width.toFloat(), image.height.toFloat())
    val scaled = source * ContentScale.Crop.computeScaleFactor(source, size)
    val target = IntSize(scaled.width.roundToInt(), scaled.height.roundToInt())
    val offset = Alignment.Center.align(target, IntSize(size.width.roundToInt(), size.height.roundToInt()), layoutDirection)
    drawImage(image, dstOffset = offset, dstSize = target)
}

fun DrawScope.drawCropped(image: ImageBitmap, rotation: Int) {
    if (rotation == 0) return drawCropped(image)
    val turned = rotation % 180 != 0
    val upright = if (turned) Size(image.height.toFloat(), image.width.toFloat()) else Size(image.width.toFloat(), image.height.toFloat())
    val scaled = upright * ContentScale.Crop.computeScaleFactor(upright, size)
    val target = if (turned) IntSize(scaled.height.roundToInt(), scaled.width.roundToInt()) else IntSize(scaled.width.roundToInt(), scaled.height.roundToInt())
    rotate(rotation.toFloat(), center) {
        drawImage(image, dstOffset = IntOffset((center.x - target.width / 2f).roundToInt(), (center.y - target.height / 2f).roundToInt()), dstSize = target)
    }
}

fun DrawScope.drawCropped(layer: GraphicsLayer, recordedAt: IntSize = layer.size) {
    val source = recordedAt.toSize()
    if (source.isEmpty()) return
    val factor = ContentScale.Crop.computeScaleFactor(source, size).scaleX
    clipRect {
        translate((size.width - source.width * factor) / 2, (size.height - source.height * factor) / 2) {
            scale(factor, pivot = Offset.Zero) { drawLayer(layer) }
        }
    }
}

@Stable
class FileFrame(private val players: MediaPlayers, private val file: String) {
    val image: ImageBitmap? get() = players.frame(file)

    val rotation: Int get() = players.rotation(file)

    fun drawn(image: ImageBitmap) {
        players[file]?.onDrawn?.invoke(image)
    }
}

internal fun codedSize(shownWidth: Int, shownHeight: Int, rotation: Int): IntSize =
    if (rotation % HALF_TURN != 0) IntSize(shownHeight, shownWidth) else IntSize(shownWidth, shownHeight)

private const val HALF_TURN = 180

@Composable
fun Modifier.fileFrame(file: String, poster: ImageBitmap?): Modifier {
    val frame = FileFrame(mediaHost().store.players, file)
    return clipToBounds().drawBehind {
        val image = frame.image
        if (image != null) drawCropped(image, frame.rotation) else poster?.let { drawCropped(it) }
        if (image != null) frame.drawn(image)
    }
}

@Composable
fun FileFrameBox(file: String, poster: ImageBitmap?, modifier: Modifier = Modifier) = Spacer(modifier.fileFrame(file, poster))
