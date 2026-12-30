package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.FriendPosts
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.sky.at
import app.fresence.media.ClipEvent
import app.fresence.media.ClipPhase
import app.fresence.media.EdgeTrack
import app.fresence.media.MediaObject
import app.fresence.media.SeekRequest
import app.fresence.model.CLIP_PREFIX
import app.fresence.model.DeviceId
import app.fresence.model.PHOTO_PREFIX
import app.fresence.model.ResolvedElement
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toInstant
import app.fresence.uikit.Answer
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fresh
import fresence.content.v1.Clip
import fresence.content.v1.Element
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import fresence.content.v1.PhotosTile
import fresence.content.v1.TileShape
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import okio.ByteString
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.Instant
import androidx.compose.ui.graphics.lerp as lerpColor

sealed interface SeriesItem {
    val id: String
    val expiresAt: Instant
    val postedAt: Instant?
    val kind: WidgetKind
    val file: String?
    val unavailable: Boolean
    val notDownloaded: Boolean get() = file == null && !unavailable

    data class Shot(override val id: String, val photo: Photo, override val file: String?, override val unavailable: Boolean = false) : SeriesItem {
        override val expiresAt: Instant get() = photo.expires_at?.toInstant() ?: Instant.fromEpochSeconds(0)
        override val postedAt: Instant? get() = photo.posted_at?.toInstant()
        override val kind: WidgetKind get() = WidgetKind.PHOTOS
    }

    data class Reel(val post: ClipPost, override val file: String?, override val unavailable: Boolean = false) : SeriesItem {
        override val id: String get() = post.id
        val clip: Clip get() = post.clip
        override val expiresAt: Instant get() = clip.expires_at?.toInstant() ?: Instant.fromEpochSeconds(0)
        override val postedAt: Instant? get() = clip.posted_at?.toInstant()
        override val kind: WidgetKind get() = WidgetKind.CLIPS
    }
}

val SeriesItem.mimeType: String
    get() = when (this) {
        is SeriesItem.Shot -> when (photo.mime) {
            PhotoMime.PHOTO_MIME_AVIF -> "image/avif"
            PhotoMime.PHOTO_MIME_WEBP -> "image/webp"
            else -> "image/jpeg"
        }
        is SeriesItem.Reel -> "video/mp4"
    }

fun ResolvedElement.seriesItem(file: String?, unavailable: Boolean = false): SeriesItem? = element.photo?.let { SeriesItem.Shot(postId, it, file, unavailable) }
    ?: element.clip?.let { SeriesItem.Reel(ClipPost(postId, it), file, unavailable) }

val SeriesOrder: Comparator<SeriesItem> = compareBy { it.postedAt ?: it.expiresAt }

enum class Segment { FRESH, SEEN }

enum class ShareReply { COPIED, SAVED }

class ShareAction(
    val reply: Answer<ShareReply>,
    val copies: Boolean = false,
    val file: (path: String, mime: String) -> Unit = { _, _ -> },
    private val send: (SeriesItem) -> Unit,
) : (SeriesItem) -> Unit {
    override fun invoke(item: SeriesItem) = send(item)
}

sealed interface RoomsPlace {
    data object Lightbox : RoomsPlace

    data class Screen(val lineUp: Dp) : RoomsPlace

    class Card(val buttons: @Composable () -> Unit) : RoomsPlace
}

/** [rooms] draws who sees the post the way its place needs it. */
class OwnPostActions(val delete: (SeriesItem) -> Unit, val rooms: (@Composable (SeriesItem, RoomsPlace) -> Unit)? = null)

@Immutable
@Suppress("ktlint:standard:max-line-length")
class TileSeries(
    items: List<SeriesItem>,
    val seen: Set<String>,
    val own: Boolean = false,
    val onShare: ((SeriesItem) -> Unit)? = null,
    val ownActions: OwnPostActions? = null,
    val owner: PostRingEntry? = null,
    val drawnRims: DrawnRims? = null,
    val place: CardMediaPlace? = null,
    private val posted: TileSeries? = null,
    val onOpened: (SeriesItem) -> Unit = {},
) {
    val offered: TileSeries get() = posted?.takeIf { it.items.isNotEmpty() } ?: this

    val items: List<SeriesItem> = items.distinctBy { it.id }
    val friend: FriendPosts? get() = owner?.posts

    fun inTiles(items: List<SeriesItem>, seen: Set<String>, drawnRims: DrawnRims, place: CardMediaPlace?): TileSeries =
        TileSeries(items, seen, own, onShare, ownActions, owner, drawnRims, place, posted = takeIf { !own && place == null }, onOpened)

    fun shown(held: String?): SeriesItem = itemOf(held) ?: items.first()

    private fun itemOf(id: String?) = items.firstOrNull { it.id == id }

    val plays: Boolean get() = items.size >= 2

    val segments: List<Segment>
        get() = if (!plays) emptyList() else items.map { if (it.id in seen) Segment.SEEN else Segment.FRESH }

    override fun equals(other: Any?): Boolean =
        other is TileSeries && items == other.items && seen == other.seen && own == other.own && onOpened == other.onOpened && onShare == other.onShare &&
            ownActions == other.ownActions && owner == other.owner &&
            drawnRims == other.drawnRims && place == other.place && posted == other.posted

    override fun hashCode(): Int = items.hashCode()
}

val SeriesKinds = listOf(WidgetKind.PHOTOS, WidgetKind.CLIPS)

val WidgetKind.showsSeries: Boolean get() = this in SeriesKinds

val WidgetView.shownKind: WidgetKind
    get() = if (widget.kind.showsSeries && newestPost()?.element?.clip != null) WidgetKind.CLIPS else widget.kind

@Stable
class SeriesPlayback internal constructor(
    val id: String,
    private val atOf: () -> Int,
    private val countOf: () -> Int,
    seekable: Boolean,
    private val fullscreenOf: () -> Boolean,
    private val setFullscreen: (Boolean) -> Unit,
    private val leaves: (at: Int) -> Boolean,
    internal val media: MediaObject = MediaObject(id),
    private val onStep: (Int) -> Unit,
) {
    internal var seekable by mutableStateOf(seekable)
    internal val phase: ClipPhase get() = media.phase
    internal var position: Duration
        get() = media.position
        set(value) {
            media.position = value
        }
    internal var restarts by mutableIntStateOf(0)
        private set
    internal var lingering by mutableStateOf(false)
        private set
    internal var keptEnded by mutableStateOf(media.phase is ClipPhase.Ended)
    internal val failed: Boolean get() = phase == ClipPhase.Failed

    internal fun fail() {
        if (!failed) media.on(ClipEvent.PlayerFailed)
    }
    internal val seeking: Boolean get() = (phase as? ClipPhase.Seeking)?.dragging == true
    internal var meterFinger by mutableStateOf(MeterFinger.AWAY)
    internal val gripped: Boolean get() = meterFinger == MeterFinger.SEEKS
    internal val seekRequest: SeekRequest? get() = (phase as? ClipPhase.Seeking)?.let { SeekRequest(it.to, it.id) }
    internal val pausedAt: Duration?
        get() = when (val now = phase) {
            is ClipPhase.Paused -> now.at
            is ClipPhase.Seeking -> now.to
            is ClipPhase.Suspended -> now.at
            is ClipPhase.Ended -> position
            else -> null
        }
    val at: Int get() = atOf()
    val count: Int get() = countOf()
    val progress: Float get() = if (length > Duration.ZERO) (position / length).toFloat().coerceIn(0f, 1f) else 0f
    internal val progressOnReturn: Float get() = if (ended && !keptEnded) 0f else progress
    val paused: Boolean
        get() = when (val now = phase) {
            is ClipPhase.Paused -> true
            is ClipPhase.Seeking -> !now.resume
            is ClipPhase.Suspended -> !now.resume
            else -> false
        }

    internal fun pauseTo(value: Boolean) {
        if (value != paused) media.on(ClipEvent.Toggle(position))
    }
    val seek: Duration? get() = (phase as? ClipPhase.Seeking)?.to
    var length: Duration
        get() = media.length
        internal set(value) {
            media.length = value
        }
    val ended: Boolean get() = phase is ClipPhase.Ended
    private var sound by mutableStateOf<Boolean?>(null)
    internal val soundKnown: Boolean get() = sound != null
    var hasSound: Boolean
        get() = sound == true
        internal set(value) {
            sound = value
        }
    var fullscreen: Boolean
        get() = fullscreenOf()
        internal set(value) {
            interact()
            setFullscreen(value)
        }
    val left: Boolean get() = leaves(at)

    internal val pausable: Boolean get() = seekable || count >= 2

    internal val scrubbable: Boolean get() = seekable && paused

    internal val onLast: Boolean get() = at == count - 1

    fun step(by: Int) {
        if (by > 0 && at + by >= count) {
            media.on(ClipEvent.PlayerEnded(onLast))
            lingering = true
            return
        }
        interact()
        onStep(by)
    }

    internal fun interact() {
        lingering = false
    }

    internal fun restart(at: Duration = Duration.ZERO) {
        interact()
        position = at.coerceIn(Duration.ZERO, length.coerceAtLeast(Duration.ZERO))
        keptEnded = false
        media.on(ClipEvent.Restarted(position))
        restarts += 1
    }

    internal fun seekBy(by: Duration) {
        interact()
        if (!seekable || length <= Duration.ZERO) return
        seekTo(position + by)
        finishSeek()
    }

    internal fun beginSeek(fraction: Float) = seekTo(length * fraction.coerceIn(0f, 1f).toDouble())

    private fun seekTo(at: Duration) {
        interact()
        val to = at.coerceIn(Duration.ZERO, length.coerceAtLeast(Duration.ZERO))
        if (ended) restart(to)
        val id = media.nextSeek()
        media.on(if (seeking) ClipEvent.SeekMoved(to, id) else ClipEvent.SeekBegan(to, id))
        position = to
    }

    internal fun finishSeek() {
        if (phase is ClipPhase.Seeking) media.on(ClipEvent.SeekReleased)
    }

    internal fun reached(id: Int, at: Duration) {
        media.on(ClipEvent.PlayerReached(id, at))
    }

    internal fun finish() {
        when {
            count > 1 -> {
                media.on(ClipEvent.PlayerEnded(onLast))
                step(1)
            }
            pausable -> media.on(ClipEvent.PlayerEnded(onLast))
            else -> restart()
        }
    }

    internal fun endHere() {
        media.on(ClipEvent.PlayerEnded(onLast))
    }

    internal fun closing() {
        media.on(ClipEvent.TileClosing(position))
    }

    internal fun togglePause() {
        interact()
        if (ended || failed) {
            restart()
        } else {
            pauseTo(!paused)
        }
    }
}

internal fun seriesPlayback(id: String, media: MediaObject, viewer: () -> MediaViewerState?) = SeriesPlayback(
    id,
    { viewer()?.placeBeside(id) ?: -1 },
    { viewer()?.postsBeside(id)?.size ?: 0 },
    false,
    { viewer()?.fullscreen == true },
    { viewer()?.showFullScreen(it) },
    { viewer()?.leaves(id) == true },
    media,
) { by -> viewer()?.stepFromEnded(id, by) }

internal data class RimShown(val unseen: Int, val left: Float?) {
    val visible: Boolean get() = unseen > 0 || left != null
}

@Stable
internal class RimLight(lit: State<Float>, ending: State<Float>, segments: State<Float>, left: State<Float>) {
    val alpha by lit
    val warning by ending
    private val segments by segments
    private val left by left

    fun cuts(length: Float, gap: Float, drawn: Float): List<RimCut> =
        rimCuts(segments.coerceAtMost(rimCapacity(length, gap)), gap / length * (1f - warning), lerp(1f, left, warning) * drawn)
}

private class LastVisibleRim(private var shown: RimShown) {
    fun after(next: RimShown): RimShown {
        if (next.visible) shown = next
        return shown
    }
}

@Composable
private fun rememberRimLight(shown: RimShown): RimLight {
    val look = remember { LastVisibleRim(shown) }.after(shown)
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val lit = animateFloatAsState(if (shown.visible) 1f else 0f, effects)
    val dark by remember(lit) { derivedStateOf { lit.value == 0f } }
    val spatial = Motion.panel(Motion.RestFraction)
    val ending = animateFloatAsState(if (look.left != null) 1f else 0f, if (dark) snap() else effects)
    val segments = animateFloatAsState(look.unseen.coerceAtLeast(1).toFloat(), if (dark) snap() else spatial)
    val left = animateFloatAsState(look.left ?: 1f, if (dark) snap() else spatial)
    return remember(lit, ending, segments, left) { RimLight(lit, ending, segments, left) }
}

internal data class RimCut(val from: Float, val to: Float, val alpha: Float)

internal fun rimCapacity(length: Float, gap: Float): Float = floor(length / (gap * SEGMENT_LEAST_GAPS)).coerceIn(1f, MAX_SEGMENTS)

internal fun rimCuts(segments: Float, gap: Float, until: Float): List<RimCut> {
    val open = gap * (segments - 1f).coerceIn(0f, 1f)
    if (open <= 0f) return listOf(RimCut(0f, until, 1f))
    return (0 until ceil(segments).toInt()).mapNotNull { i ->
        val from = i / segments + open / 2
        val to = minOf(minOf((i + 1) / segments, 1f) - open / 2, until)
        if (to > from) RimCut(from, to, (segments - i).coerceAtMost(1f)) else null
    }
}

@Composable
internal fun MediaRim(rim: TileRim?, ending: Lifetime?, tile: String, shape: TileShape) {
    val fresh = rim?.fresh.orEmpty()
    val shown = RimShown(fresh.size, ending?.let { life -> derivedAtMinute(life) { life.arcLeft(it) } })
    val colors = MaterialTheme.colorScheme
    val outline = shape.outline()
    val drawn = rememberRimDrawIn(fresh, tile, rim?.drawnRims)
    val light = rememberRimLight(shown)
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val stroke = Stroke(RimWidth.toPx(), cap = StrokeCap.Round)
            val track = EdgeTrack.inside(outline.createOutline(size, layoutDirection, this), size, stroke.width / 2)
                ?: return@drawWithCache onDrawBehind {}
            val whole = Path().also { track.travelled(1f, it) }
            val piece = Path()
            onDrawBehind {
                if (light.alpha == 0f) return@onDrawBehind
                val color = lerpColor(colors.primary, colors.error, light.warning)
                if (light.warning > 0f) drawPath(whole, color, light.alpha * light.warning * RIM_TRACK_ALPHA, stroke)
                light.cuts(track.length, SegmentGap.toPx() + stroke.width, drawn.value).forEach { cut ->
                    track.around((cut.from + cut.to) / 2, track.length * (cut.to - cut.from), piece)
                    drawPath(piece, color, light.alpha * cut.alpha, stroke)
                }
            }
        },
    )
}

data class TileRim(val fresh: Set<String>, val drawnRims: DrawnRims? = null)

fun TileSeries.unseenRim(): TileRim? = if (own) null else TileRim(items.map { it.id }.filterNotTo(HashSet()) { it in seen }, drawnRims)

class DrawnRims {
    private val drawn = HashSet<Pair<String, String>>()

    internal fun anyNew(tile: String, fresh: Set<String>): Boolean = fresh.any { tile to it !in drawn }

    internal fun draw(tile: String, fresh: Set<String>): Boolean = anyNew(tile, fresh).also { fresh.mapTo(drawn) { tile to it } }
}

@Composable
internal fun rememberRimDrawIn(fresh: Set<String>, tile: String, kept: DrawnRims?): Animatable<Float, AnimationVector1D> {
    val rims = kept ?: remember { DrawnRims() }
    val focused = LocalWindowInfo.current.isWindowFocused
    val drawn = remember { Animatable(if (focused && rims.anyNew(tile, fresh)) 0f else 1f) }
    val latest by rememberUpdatedState(fresh)
    LaunchedEffect(focused, tile, rims) {
        if (!focused) return@LaunchedEffect
        if (!rims.anyNew(tile, latest)) drawn.snapTo(1f)
        snapshotFlow { latest }
            .filter { rims.draw(tile, it) }
            .collectLatest {
                drawn.snapTo(0f)
                drawn.animateTo(1f, tween(RIM_DRAW_MS, easing = FastOutSlowInEasing))
            }
    }
    return drawn
}

internal val StageTrack = Color.White.copy(alpha = 0.35f)
private val RimWidth = 3.dp
private val RimGap = 2.dp
internal val RimBand = RimWidth + RimGap
private val SegmentGap = 5.dp
private const val MAX_SEGMENTS = 6f
private const val SEGMENT_LEAST_GAPS = 4f
private const val RIM_TRACK_ALPHA = 0.3f
private const val RIM_DRAW_MS = 900

internal fun WidgetView.withItem(item: SeriesItem): WidgetView {
    val shot = item as? SeriesItem.Shot
    val id = "${if (shot != null) PHOTO_PREFIX else CLIP_PREFIX}${item.id}"
    val element = Element(id = id, photo = shot?.photo, clip = (item as? SeriesItem.Reel)?.clip)
    return copy(
        widget = widget.copy(photos = PhotosTile()),
        state = WidgetState.Shown(
            mapOf(id to ResolvedElement(DeviceId(ByteString.EMPTY), element, Instant.fromEpochSeconds(0), stale = false)),
            null,
            offline = false,
        ),
    )
}
