package app.fresence.media.strip

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.media.RecentCache
import app.fresence.media.codedSize
import app.fresence.media.mediaHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlin.coroutines.CoroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

const val FILM_STRIP_FRAMES = 5

val FilmStripSize = DpSize(196.dp, 38.dp)

// The viewer opens its player first, and a post swiped past costs no decoding.
internal val FilmStripSettle = 400.milliseconds

private const val KEPT_STRIPS = 8

private val NoFrames: List<ImageBitmap?> = List(FILM_STRIP_FRAMES) { null }

private val Strips = FilmStrips()

// Every call blocks and runs on [stripDecodesOn].
interface ClipStripDecoder {
    val stripDecodesOn: CoroutineContext get() = Dispatchers.Default

    fun openStrip(file: String): ClipStripReader?
}

interface ClipStripReader : AutoCloseable {
    val length: Duration

    // The frame as shown, just large enough for a center crop to fill [cell].
    fun frameAt(at: Duration, cell: IntSize): ImageBitmap?
}

internal expect val PlatformStripDecoder: ClipStripDecoder?

fun filmStripTimes(length: Duration, count: Int = FILM_STRIP_FRAMES): List<Duration> = List(count) { length * ((it + 0.5) / count) }

// The longer side of the box a video is scaled into so that it covers [cell]; a smaller video stays as it is.
internal fun stripBoxSide(width: Int, height: Int, rotation: Int, cell: IntSize): Int {
    val shown = codedSize(width, height, rotation)
    val scale = max(cell.width.toDouble() / shown.width, cell.height.toDouble() / shown.height).coerceAtMost(1.0)
    return ceil(max(width, height) * scale).toInt()
}

class FilmStrips {
    private data class Key(val file: String, val cell: IntSize)

    private val kept = RecentCache<Key, List<ImageBitmap?>>(KEPT_STRIPS)

    // One clip at a time: strips never hold more than one decoder beside the playing one.
    private val turn = Mutex()

    fun kept(file: String, cell: IntSize): List<ImageBitmap?>? = kept[Key(file, cell)]

    // Emits [FILM_STRIP_FRAMES] slots, filled from the first; only a complete strip is kept.
    fun frames(decoder: ClipStripDecoder, file: String, cell: IntSize): Flow<List<ImageBitmap?>> = flow {
        val key = Key(file, cell)
        kept[key]?.let {
            emit(it)
            return@flow
        }
        delay(FilmStripSettle)
        turn.withLock {
            val frames = kept[key]
            if (frames != null) emit(frames) else emitAll(decoded(decoder, key).flowOn(decoder.stripDecodesOn))
        }
    }

    private fun decoded(decoder: ClipStripDecoder, key: Key): Flow<List<ImageBitmap?>> = flow {
        val reader = decoder.openStrip(key.file) ?: return@flow
        reader.use {
            val slots = NoFrames.toMutableList()
            filmStripTimes(it.length).forEachIndexed { i, at ->
                // A blocking decode cannot be interrupted, so a cancel is taken between frames.
                yield()
                currentCoroutineContext().ensureActive()
                slots[i] = it.frameAt(at, key.cell)
                emit(slots.toList())
            }
            if (slots.all { frame -> frame != null }) kept[key] = slots.toList()
        }
    }
}

// [FILM_STRIP_FRAMES] frames spread over the clip for a strip of [FilmStripSize], null until decoded and where the
// platform decodes none; the caller shows the cover there. A null [file] or leaving the composition stops decoding.
@Composable
fun rememberFilmStrip(file: String?): List<ImageBitmap?> {
    val decoder = mediaHost().decoder as? ClipStripDecoder ?: PlatformStripDecoder
    val cell = with(LocalDensity.current) { IntSize((FilmStripSize.width / FILM_STRIP_FRAMES).roundToPx(), FilmStripSize.height.roundToPx()) }
    var frames by remember(file, cell) { mutableStateOf(file?.let { Strips.kept(it, cell) } ?: NoFrames) }
    LaunchedEffect(decoder, file, cell) {
        if (file == null || decoder == null) return@LaunchedEffect
        Strips.frames(decoder, file, cell).collect { frames = it }
    }
    return frames
}
