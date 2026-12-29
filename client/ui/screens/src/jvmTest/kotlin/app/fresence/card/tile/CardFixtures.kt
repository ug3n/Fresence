package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import app.fresence.media.ClipDecoder
import app.fresence.media.SeekRequest
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.ui.editor.height
import fresence.content.v1.Clip
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.Widget
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal val PhoneWindow = Size(360f, 640f)

internal fun photoOf(id: String, expiresAt: Instant, postedAt: Instant? = null) = Photo(
    media_id = id.encodeUtf8(),
    key = "fixture-key".encodeUtf8(),
    mime = PhotoMime.PHOTO_MIME_JPEG,
    width = 4,
    height = 3,
    expires_at = expiresAt.toWire(),
    posted_at = postedAt?.toWire(),
)

internal fun clipOf(id: String, expiresAt: Instant, postedAt: Instant? = null) = Clip(
    media_id = id.encodeUtf8(),
    key = "fixture-key".encodeUtf8(),
    expires_at = expiresAt.toWire(),
    posted_at = postedAt?.toWire(),
    thumbhash = ByteString.EMPTY,
)

internal fun shot(id: String, minutesAgo: Int, now: Instant) = photoOf(id, now + 1.hours, now - minutesAgo.hours / 60).toShot("$id.jpg")

internal fun reel(id: String, minutesAgo: Int, now: Instant) = clipOf(id, now + 1.hours, now - minutesAgo.hours / 60).toReel("$id.mp4")

internal typealias ShowFrame = (ImageBitmap, Duration, Duration) -> Unit

internal class FakeClipDecoder(
    private val decodeTime: Long = 0,
    private val endingPlays: Int = 0,
    private val playhead: Duration? = null,
    private val length: Duration = Duration.ZERO,
    private val endsOn: Deferred<Unit>? = null,
    private val fails: Boolean = false,
    private val soundIn: (String) -> Boolean = { false },
    private val still: (String) -> ImageBitmap = { ImageBitmap(1, 1) },
    private val frame: (String) -> ImageBitmap = { ImageBitmap(1, 1) },
    private val advance: Duration = Duration.ZERO,
    private val mutedShows: Boolean = false,
    private val showsSeeks: Boolean = false,
    override val playsOn: CoroutineContext = EmptyCoroutineContext,
    private val playing: (suspend (file: String, from: Duration?, show: ShowFrame) -> Unit)? = null,
) : ClipDecoder {
    val decodes = AtomicInteger()
    val plays = AtomicInteger()
    val starts = CopyOnWriteArrayList<Duration?>()
    val loudFiles = CopyOnWriteArrayList<String>()
    val prepares = CopyOnWriteArrayList<String>()
    val pauses = ConcurrentHashMap<String, StateFlow<Duration?>>()
    val mutes = ConcurrentHashMap<String, StateFlow<Boolean>>()

    @Volatile
    var pausedAt: StateFlow<Duration?> = MutableStateFlow(null)

    override fun firstFrame(file: String): ImageBitmap {
        decodes.incrementAndGet()
        Thread.sleep(decodeTime)
        return still(file)
    }

    override fun hasSound(file: String): Boolean = soundIn(file)

    override fun prepare(file: String) {
        prepares += file
    }

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        lastSeek: StateFlow<SeekRequest?>,
        muted: StateFlow<Boolean>,
        box: StateFlow<IntSize>,
        show: ShowFrame,
    ) {
        mutes[file] = muted
        play(file, sound, limit, pausedAt, show)
    }

    override suspend fun play(file: String, sound: Boolean, limit: Duration?, pausedAt: StateFlow<Duration?>, show: ShowFrame) {
        if (!sound && !mutedShows) awaitCancellation()
        val from = pausedAt.value
        if (sound) {
            this.pausedAt = pausedAt
            pauses[file] = pausedAt
            starts += from
            loudFiles += file
            if (fails) throw IllegalStateException("decoder init failed")
        }
        playing?.let { return it(file, from, show) }
        playhead?.let { show(frame(file), from?.plus(advance) ?: it, length) }
        if (!sound) awaitCancellation()
        coroutineScope {
            val seeks = if (showsSeeks && playhead != null) launch { pausedAt.drop(1).filterNotNull().collect { show(frame(file), it, length) } } else null
            ended()
            seeks?.cancel()
        }
    }

    private suspend fun ended() {
        endsOn?.let {
            it.await()
            return
        }
        if (plays.incrementAndGet() > endingPlays) awaitCancellation()
    }
}

private val Widget.refElement: String?
    get() = (measure?.ref ?: media?.ref ?: game?.ref ?: weather?.ref ?: chess?.ref ?: clock?.ref ?: air?.ref ?: flight?.ref)?.element

internal fun List<Widget>.views(elements: Map<String, Element> = emptyMap()): List<WidgetView> = map { widget ->
    if (widget.refElement?.let { it !in elements } == true) WidgetView(widget, WidgetState.Absent, null) else shown(widget, elements)
}

internal fun Photo.toShot(file: String?, unavailable: Boolean = false) = SeriesItem.Shot(media_id.utf8(), this, file, unavailable)

internal fun Clip.toReel(file: String?, unavailable: Boolean = false) = SeriesItem.Reel(ClipPost(media_id.utf8(), this), file, unavailable)
