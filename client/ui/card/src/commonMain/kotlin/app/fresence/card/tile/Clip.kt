@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:mutable-state-autoboxing")

package app.fresence.card.tile

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.times
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.media.FetchMark
import app.fresence.card.media.LastClipLinger
import app.fresence.card.media.MovedClip
import app.fresence.card.media.OriginMedia
import app.fresence.card.media.Placeholder
import app.fresence.card.media.SeriesOrigin
import app.fresence.card.media.aspect
import app.fresence.card.media.onPage
import app.fresence.card.media.viewedItem
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.ON_SCREEN_FRACTION
import app.fresence.card.motion.ScreenPresence
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.tileMotion
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_no_clip
import app.fresence.card.sky.at
import app.fresence.media.ClipDecoder
import app.fresence.media.ClipPhase
import app.fresence.media.ClipPlayback
import app.fresence.media.ClipVideo
import app.fresence.media.ClipVideoCovers
import app.fresence.media.EdgeTrack
import app.fresence.media.FileFrameBox
import app.fresence.media.FrameCache
import app.fresence.media.Leases
import app.fresence.media.LocalMediaHost
import app.fresence.media.MediaHost
import app.fresence.media.MediaPlayers
import app.fresence.media.RecentCache
import app.fresence.media.StillDrawing
import app.fresence.media.drawCropped
import app.fresence.media.playingLoop
import app.fresence.media.rememberPictureWait
import app.fresence.model.WidgetView
import app.fresence.thumbhash.RgbaImage
import app.fresence.thumbhash.thumbHashAspect
import app.fresence.thumbhash.thumbHashImage
import app.fresence.uikit.FrameCount
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.pressLayer
import app.fresence.uikit.rememberFed
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.Clip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val CLIP_FRAME_CACHE_SIZE = 8
private const val CLIP_PREVIEW_CACHE_SIZE = 32
private val ClipStartDwell = 400.milliseconds
const val CLIP_SYMBOL = "video_camera_front"
private val ProgressStroke = 3.dp
private val ProgressBacking = ProgressStroke + 2.dp
private val ProgressInset = 1.dp
private const val PROGRESS_TRACK_ALPHA = 0.3f
private const val PROGRESS_BACKING_ALPHA = 0.25f

expect suspend fun clipFirstFrame(file: String, side: Int? = null, decoder: ClipDecoder? = null): ImageBitmap?

expect fun RgbaImage.toImageBitmap(): ImageBitmap

expect suspend fun clipHasSound(file: String, decoder: ClipDecoder? = null): Boolean

@Stable
class ClipAudio {
    var loud: Any? by mutableStateOf(null)
        internal set

    internal fun release(token: Any) {
        if (loud === token) loud = null
    }
}

// What the tiles of one screen share: who plays with sound, the opened viewer's mute, the areas that keep a hold press
// off the room swipe and the menu, and the desktop frame decoder (android and web decode clips themselves).
@Stable
class CardAmbient(val decoder: ClipDecoder? = null, val stills: ClipStills = ClipStills.Shared, still: StillDrawing? = null) {
    val claims = HoldClaims()
    val audio = ClipAudio()
    var list: CardList? = null
    val media = MediaHost(decoder, still)
}

val LocalCardAmbient = staticCompositionLocalOf<CardAmbient?> { null }

infix fun ProvidableCompositionLocal<CardAmbient?>.providesWithMedia(ambient: CardAmbient?): Array<ProvidedValue<*>> =
    arrayOf(this provides ambient, LocalMediaHost provides ambient?.media)

// A tile outside any provider gets a holder of its own: its sound is not arbitrated with other tiles and nothing sees its claims.
@Composable
fun cardAmbient(): CardAmbient = LocalCardAmbient.current ?: remember { CardAmbient() }

@Stable
class ClipSound internal constructor(private val audio: ClipAudio) {
    internal val token = Any()
    var available by mutableStateOf(false)
        internal set
    val loud: Boolean get() = audio.loud === token

    internal fun release() = audio.release(token)

    fun toggle() {
        if (loud) audio.release(token) else audio.loud = token
    }
}

@Composable
fun rememberClipSound(): ClipSound {
    val audio = cardAmbient().audio
    return remember(audio) { ClipSound(audio) }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.ClipTile(view: WidgetView, file: String?, live: Boolean, sound: ClipSound = rememberClipSound()) {
    val post = view.newestPost()
    val clip = post?.element?.clip?.let { body -> remember(post) { ClipPost(post.postId, body) } }
    if (clip == null) {
        Placeholder(CLIP_SYMBOL, stringResource(Res.string.tile_no_clip), Modifier.padding(inset()))
        return
    }
    val opening = LocalTileOpening.current
    val viewed = opening?.viewer?.viewedItem(clip.id)
    val series = (opening?.series?.takeIf { opening.opened } ?: opening?.farewell?.takeIf { it.id == clip.id }).takeIf { viewed == null }
    val presence = rememberScreenPresence(ON_SCREEN_FRACTION, ClipStartDwell)
    Box(Modifier.fillMaxSize().then(presence.tracker)) {
        if (viewed != null && opening.opened) SeriesOrigin(opening.viewer, opening, viewed) else ShownClip(clip, file, live, sound, series, presence)
    }
}

@Composable
private fun BoxScope.ShownClip(clip: ClipPost, file: String?, live: Boolean, sound: ClipSound, series: SeriesPlayback?, presence: ScreenPresence) {
    if (file != null && series != null) {
        // BoxWithConstraints runs a stale content lambda when only LocalTileOpening changes, so the new series can pair with the previous clip for one pass.
        if (series.id == clip.id) key(series, file, series.restarts) { OpenedClip(clip, file, series) }
    } else {
        ClipFace(Backdrop.Clip(clip, file), live, loops = true, sound, presence, onDraw = {}, Modifier.fillMaxSize())
        if (file == null) FetchMark(unavailable = { it.clipUnavailable }, tint = Color.White)
    }
}

@Composable
fun ClipStill(still: ImageBitmap?, modifier: Modifier = Modifier) {
    Spacer(modifier.clipToBounds().drawBehind { still?.let { drawCropped(it) } })
}

@Composable
fun ClipBackdrop(backdrop: Backdrop.Clip, live: Boolean, modifier: Modifier = Modifier, onDraw: () -> Unit = {}) {
    val presence = rememberScreenPresence(ON_SCREEN_FRACTION, ClipStartDwell)
    ClipFace(backdrop, live, loops = false, rememberClipSound(), presence, onDraw, modifier.then(presence.tracker))
}

@Composable
private fun rememberStillShown(clip: ClipPost, file: String?, side: Int, onShow: () -> Unit): ImageBitmap? {
    val still = rememberClipStill(clip, file, side)
    val shown by rememberUpdatedState(onShow)
    ShownTimeEffect(still != null) {
        if (still == null) awaitFrame(withFrameMillis { it } + ADMIT_MS)
        shown()
    }
    return still
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun ClipFace(post: Backdrop.Clip, live: Boolean, loops: Boolean, sound: ClipSound, presence: ScreenPresence, onDraw: () -> Unit, modifier: Modifier) {
    val (clip, file) = post
    var side by remember { mutableStateOf(0) }
    val still = rememberStillShown(clip, file, side, onDraw)
    val ambient = cardAmbient()
    var kept by remember { mutableStateOf(false) }
    val closing = LocalTilesClosing.current
    val onScreen = rememberFed(presence, closing) { presence.visible || (closing() && kept) }
    SideEffect { kept = onScreen }
    var rested by remember(file) { mutableStateOf(false) }
    val loud = sound.loud
    val limit = LocalAnimationLimit.current
    DisposableEffect(sound) {
        onDispose {
            sound.release()
            sound.available = false
        }
    }
    var shownOnce by remember(file) { mutableStateOf(false) }
    LaunchedEffect(onScreen) {
        if (onScreen) {
            shownOnce = true
        } else {
            sound.release()
            rested = false
            if (shownOnce) {
                file?.let(ambient.media.store.players::rewindEnded)
            }
        }
    }
    val video = file?.takeIf { live && tileMotion() }
    val ended = video != null && ambient.media.store.players[video]?.ended == true
    val playing = video != null && onScreen && (loud || (loops && !rested && !ended))
    val restsOnEnd = video != null && onScreen && !playing && ended
    MarkFrames(FrameCount.ANIMATED_TILES, playing)
    val decoder = ambient.decoder
    LaunchedEffect(video, loops) { sound.available = loops && video != null && cachedClipHasSound(video, decoder) }
    LaunchedEffect(loud) {
        if (!loud) return@LaunchedEffect
        rested = false
        file?.let(ambient.media.store.players::rewindEnded)
    }
    val soundPress = remember { MutableInteractionSource() }
    val tap = if (video == null || loops) {
        Modifier
    } else {
        Modifier.pressLayer(soundPress, LocalTileShape.current.outline(), tint = Color.White)
            .clickable(soundPress, indication = null) { sound.toggle() }
    }
    Box(
        modifier
            .onSizeChanged { side = max(it.width, it.height) }
            .then(tap),
    ) {
        val covered = video != null && (playing || restsOnEnd) && ClipVideoCovers
        if (!covered) ClipStill(still, Modifier.fillMaxSize())
        if (file != null && !playing) FileFrameBox(file, still, Modifier.fillMaxSize())
        if (video != null && playing) {
            ClipVideo(
                video,
                sound = loud,
                limit = limit.takeIf { !loud },
                onEnded = {
                    sound.release()
                    rested = limit != null
                    if (loops && !rested) ambient.media.store.players.rewindEnded(video)
                },
                modifier = Modifier.fillMaxSize(),
                cover = still,
            )
        }
    }
}

@Composable
internal fun SeriesPlayback.ClaimClipAudio(audio: ClipAudio, muted: Boolean) {
    val token = remember(this) { Any() }
    val audible = (phase is ClipPhase.Playing || phase is ClipPhase.Seeking) && !paused && hasSound && !muted
    LaunchedEffect(audible) {
        if (!audible) return@LaunchedEffect
        audio.loud = token
        snapshotFlow { audio.loud }.first { it !== token }
        pauseTo(true)
    }
    DisposableEffect(token, audible) { onDispose { audio.release(token) } }
}

internal fun ClipPost.aspect(still: ImageBitmap?): Float = still?.let { it.width.toFloat() / it.height } ?: thumbHashAspect(thumbhash) ?: 1f

@Composable
internal fun TileOpening?.stillSide(): Int = this?.openedSize?.let { with(LocalDensity.current) { maxOf(it.width, it.height).roundToPx() } } ?: 0

@Composable
private fun OpenedClip(clip: ClipPost, file: String, series: SeriesPlayback) {
    val still = rememberClipStill(clip, file, LocalTileOpening.current.stillSide())
    val blur = remember(clip.thumbhash) { clipPreview(clip.thumbhash) }
    val aspect = clip.aspect(still)
    val player = remember(file) { Leases.player(file) }
    val ambient = cardAmbient()
    val start = rememberClipStart(file, series, ambient.media.store.players)
    series.ClaimClipAudio(ambient.audio, ambient.media.muted)
    val decoder = ambient.decoder
    LaunchedEffect(file) { series.hasSound = clipHasSound(file, decoder) }
    val opening = LocalTileOpening.current
    val viewer = opening?.viewer
    var mounted by remember(file) { mutableStateOf(true) }
    DisposableEffect(file) {
        onDispose {
            mounted = false
            player.release()
        }
    }
    series.StepsPastFailure()
    val players = ambient.media.store.players
    fun cover() = players[file]?.frame?.takeIf { series.ended } ?: still
    val video: @Composable () -> Unit = { player(series.clipPlayback(start, cover()), Modifier.fillMaxSize()) }
    val view: @Composable (target: Boolean) -> Unit = { target ->
        val shown = target && series.showsClip && mounted
        val landed = viewer == null || viewer.landed?.id == series.id
        OpenedClipFace(blur, cover(), live = shown) {
            if (landed) MovedClip(viewer, player, video) else FileFrameBox(file, cover(), Modifier.fillMaxSize())
        }
    }
    Box(
        Modifier.fillMaxSize().onPage(viewer?.pager, opening, clip.id) { viewer?.fullscreen == true },
        contentAlignment = Alignment.Center,
    ) {
        OriginMedia(clip.id, aspect, view = view)
    }
}

private class ClipStart(val at: Duration, val onLoop: Boolean)

@Composable
private fun rememberClipStart(file: String, series: SeriesPlayback, players: MediaPlayers): ClipStart = remember(file, series.restarts) {
    Snapshot.withoutReadObservation {
        if (series.length == Duration.ZERO && series.restarts == 0) {
            series.position = playingLoop(players, file)?.at ?: Duration.ZERO
        }
        ClipStart(series.position, onLoop = series.restarts == 0)
    }
}

private val SeriesPlayback.showsClip get() = !failed && (!ended || onLast && !keptEnded)

@Composable
private fun SeriesPlayback.StepsPastFailure() = LaunchedEffect(failed, onLast) {
    if (!failed || onLast) return@LaunchedEffect
    delay(LastClipLinger)
    if (!left) step(1)
}

private fun SeriesPlayback.clipPlayback(start: ClipStart, cover: ImageBitmap?) = ClipPlayback(
    onEnded = {
        if (phase is ClipPhase.Playing) {
            position = length
            if (left) endHere() else finish()
        }
    },
    onFailed = ::fail,
    onProgress = { at, total ->
        if (seek == null) position = at
        length = total
    },
    pausedAt = pausedAt,
    startAt = start.at,
    cover = cover,
    seek = seekRequest,
    onSeeked = ::reached,
    startsOnLoop = start.onLoop,
)

@Composable
private fun OpenedClipFace(blur: ImageBitmap?, cover: ImageBitmap?, live: Boolean, video: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
    val covered = live && cover != null && ClipVideoCovers
    if (blur != null && !covered) Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    if (cover != null && !covered) Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    if (live) video()
}

@Composable
internal fun rememberEdgeTrack(size: IntSize): EdgeTrack? {
    val tileShape = LocalTileShape.current
    val shape = tileShape.outline()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(tileShape, size, density, direction) {
        if (size.width <= 0 || size.height <= 0) return@remember null
        val box = size.toSize()
        EdgeTrack.inside(shape.createOutline(box, direction, density), box, with(density) { ProgressInset.toPx() })
    }
}

internal fun Modifier.edgeProgress(track: EdgeTrack, fraction: () -> Float, color: Color = Color.White): Modifier = drawWithCache {
    val stroke = Stroke(ProgressStroke.toPx(), cap = StrokeCap.Round)
    val backing = Stroke(ProgressBacking.toPx())
    val done = Path()
    onDrawBehind {
        drawPath(track.path, Color.Black.copy(alpha = PROGRESS_BACKING_ALPHA), style = backing)
        drawPath(track.path, Color.White.copy(alpha = PROGRESS_TRACK_ALPHA), style = stroke)
        track.travelled(fraction(), done)
        drawPath(done, color, style = stroke)
    }
}

private val ClipSounds = RecentCache<String, Boolean>(CLIP_FRAME_CACHE_SIZE)

private val ClipPreviews = RecentCache<ByteString, ImageBitmap>(CLIP_PREVIEW_CACHE_SIZE)

@Suppress("ktlint:standard:max-line-length")
private suspend fun cachedClipHasSound(file: String, decoder: ClipDecoder?): Boolean =
    ClipSounds[file] ?: clipHasSound(file, decoder).also { ClipSounds[file] = it }

class ClipStills(internal val offMain: suspend (suspend () -> ImageBitmap?) -> ImageBitmap? = { decode -> withContext(Dispatchers.Default) { decode() } }) {
    internal val frames = FrameCache<ImageBitmap>(CLIP_FRAME_CACHE_SIZE)

    // All tiles of a new clip miss the cache at once; decoding their frames in parallel cost hundreds of MB on the desktop.
    internal val turn = Mutex()

    // Touched only inside turn: frames belongs to the caller's thread, this one to the lock.
    internal val decodedInTurn = LinkedHashMap<String, ImageBitmap>()

    companion object {
        val Shared = ClipStills()
    }
}

data class ClipPost(val id: String, val clip: Clip) {
    val thumbhash: ByteString get() = clip.thumbhash
}

fun clipFrameKey(clip: ClipPost, file: String) = "${clip.id}:$file"

suspend fun cachedClipFrame(key: String, file: String, side: Int, decoder: ClipDecoder? = null, stills: ClipStills = ClipStills.Shared): ImageBitmap? {
    stills.frames.get(key, side)?.let { return it }
    val frame = stills.offMain {
        stills.turn.withLock {
            val turnKey = "$key@$side"
            val decoded = stills.decodedInTurn
            decoded[turnKey] ?: clipFirstFrame(file, side, decoder)?.also {
                decoded[turnKey] = it
                while (decoded.size > DECODED_IN_TURN_SIZE) decoded.remove(decoded.keys.first())
            }
        }
    }
    return frame?.also { stills.frames.put(key, side, it) }
}

private const val DECODED_IN_TURN_SIZE = 8

@Composable
fun rememberClipStill(clip: ClipPost, file: String?, side: Int): ImageBitmap? {
    val downloadedFromStart = remember(clip.id) { file != null }
    val preview = if (downloadedFromStart) null else remember(clip.thumbhash) { clipPreview(clip.thumbhash) }
    return rememberClipFrame(clip, file, side) ?: preview
}

@Composable
fun rememberClipFrame(clip: ClipPost, file: String?, side: Int): ImageBitmap? {
    val key = file?.let { clipFrameKey(clip, it) }
    val ambient = cardAmbient()
    val decoder = ambient.decoder
    val stills = ambient.stills
    var frame by remember(key) { mutableStateOf(key?.let { stills.frames.get(it, side = 0) }) }
    val wait = key?.let { rememberPictureWait(it) }
    LaunchedEffect(key, side) {
        if (file == null || key == null || side <= 0) return@LaunchedEffect
        val still = cachedClipFrame(key, file, side, decoder, stills)
        if (still == null) {
            wait?.failed()
        } else {
            frame = still
            wait?.arrived()
        }
    }
    return frame
}

fun clipPreview(thumbhash: ByteString): ImageBitmap? =
    ClipPreviews[thumbhash] ?: thumbHashImage(thumbhash)?.toImageBitmap()?.also { ClipPreviews[thumbhash] = it }
