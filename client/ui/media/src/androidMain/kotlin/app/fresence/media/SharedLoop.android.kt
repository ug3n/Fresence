package app.fresence.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageFormat
import android.graphics.Picture
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import app.fresence.media.frames.ImageRelease
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val FILE_PLAYERS = 4
private val filePlayers = Semaphore(FILE_PLAYERS)

private const val READER_IMAGES = 6
private const val HELD_IMAGES_MAX = READER_IMAGES - 2
private const val FULL_TURN = 360

private class Held(val seq: Int, val image: Image, val frame: ImageBitmap) {
    val timestamp = image.timestamp
}

// The decoder may still write into an image it handed over; the GPU does not wait for that by itself.
private fun Image.writing(): () -> Unit {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return {}
    val fence = try {
        fence
    } catch (_: IOException) {
        return {}
    }
    return { fence.use { it.awaitForever() } }
}

private class RenderedFrames(private val window: Window, private val onRendered: (startedAt: Long) -> Unit) {
    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        onRendered(metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP))
    }

    init {
        window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
    }

    fun stop() = window.removeOnFrameMetricsAvailableListener(listener)
}

private tailrec fun Context.activityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.activityWindow()
    else -> null
}

@OptIn(UnstableApi::class)
private class SharedLoop(private val owner: FilePlayer) : FileEngine {
    var player by mutableStateOf<ExoPlayer?>(null)
    private var lease: Lease<ExoPlayer>? = null
    var passes by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    var closing: Runnable? = null
    val shown = ShownFrame()
    private val main = Handler(Looper.getMainLooper())
    private var decodeThread: HandlerThread? = null
    private val held = ArrayList<Held>()
    private var reader: ImageReader? = null
    private val release = ImageRelease(HELD_IMAGES_MAX)
    private var renderedFrames: RenderedFrames? = null
    private var seq = 0
    private val counter = VideoFrameMetadataListener { presentationTimeUs, releaseTimeNs, _, _ ->
        main.post { shown.released(releaseTimeNs, presentationTimeUs.microseconds) }
    }

    suspend fun started(context: Context, players: MediaPlayers, file: String, onError: (Throwable) -> Unit) {
        if (player != null || failed) return
        if (!filePlayers.tryAcquire()) {
            SharedLoops.closeOneIdle(players)
            filePlayers.acquire()
        }
        if (player == null && !failed) start(context, file, onError) else filePlayers.release()
    }

    private fun start(context: Context, file: String, onError: (Throwable) -> Unit) {
        val leased = Leases.exoPlayer(context, file)
        lease = leased
        owner.onDrawn = ::drawn
        renderedFrames = context.activityWindow()?.let { RenderedFrames(it, ::rendered) }
        player = leased.value.apply {
            addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) passes++
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    owner.ended = playbackState == Player.STATE_ENDED
                }

                override fun onTracksChanged(tracks: Tracks) {
                    tracks.videoFormat()?.let { reading(this@apply, it.width, it.height, it.rotationDegrees) }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    val rotation = videoFormat?.rotationDegrees ?: 0
                    val coded = codedSize(videoSize.width, videoSize.height, rotation)
                    reading(this@apply, coded.width, coded.height, rotation)
                }

                override fun onPlayerError(error: PlaybackException) {
                    onError(error)
                    failed = true
                    main.post { stop() }
                }
            })
            setVideoFrameMetadataListener(counter)
            if (owner.at > Duration.ZERO) seekTo(owner.at.inWholeMilliseconds)
        }
    }

    // The player decodes video only once it has a surface, so the reader is sized from the track before the first frame.
    private fun reading(video: ExoPlayer, codedWidth: Int, codedHeight: Int, rotation: Int) {
        if (codedWidth <= 0 || codedHeight <= 0) return
        owner.rotation = rotation % FULL_TURN
        if (reader?.let { it.width == codedWidth && it.height == codedHeight } == true) return
        if (reader != null) detachFrame()
        closeReader()
        val thread = decodeThread ?: HandlerThread("file-frames").also { it.start() }.also { decodeThread = it }
        reader = ImageReader.newInstance(codedWidth, codedHeight, ImageFormat.PRIVATE, READER_IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).also {
            it.setOnImageAvailableListener(::received, Handler(thread.looper))
            video.setVideoSurface(it.surface)
        }
    }

    private fun received(source: ImageReader) {
        val (next, awaitWritten) = synchronized(held) {
            handBack(release.makeRoom())
            val image = try {
                source.acquireLatestImage()
            } catch (_: IllegalStateException) {
                null
            } ?: return
            val buffer = image.hardwareBuffer
            val bitmap = buffer?.let { Bitmap.wrapHardwareBuffer(it, ColorSpace.get(ColorSpace.Named.SRGB)).also { _ -> it.close() } }
            if (bitmap == null) return image.close()
            release.acquired(seq)
            Held(seq++, image, bitmap.asImageBitmap()).also(held::add) to image.writing()
        }
        awaitWritten()
        main.post { published(next) }
    }

    private fun handBack(seqs: List<Int>) {
        val back = held.filter { it.seq in seqs }
        held.removeAll(back)
        back.forEach { it.image.close() }
    }

    private fun published(next: Held) {
        if (!synchronized(held) { release.published(next.seq) }) return
        shown.shown(next.timestamp)
        owner.shows(next.frame, shown.at ?: player?.currentPosition?.milliseconds ?: Duration.ZERO)
    }

    private fun drawn(frame: ImageBitmap) {
        synchronized(held) {
            val at = held.firstOrNull { it.frame === frame }?.seq ?: return
            handBack(release.drawn(at, System.nanoTime()))
        }
    }

    private fun rendered(startedAt: Long) {
        synchronized(held) { handBack(release.rendered(startedAt)) }
    }

    val lendable: ExoPlayer? get() = player.takeUnless { failed }

    // A reader's image aliases once it closes, and reading it back to copy it can fail, so the GPU draws the kept frame.
    private fun detachFrame() {
        val current = owner.frame?.asAndroidBitmap() ?: return
        val picture = Picture()
        picture.beginRecording(current.width, current.height).drawBitmap(current, 0f, 0f, null)
        picture.endRecording()
        owner.frame = try {
            Bitmap.createBitmap(picture, current.width, current.height, Bitmap.Config.HARDWARE).asImageBitmap()
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun closeReader() {
        synchronized(held) {
            reader?.close()
            held.forEach { it.image.close() }
            held.clear()
            release.clear()
        }
        reader = null
    }

    fun cancelClosing() {
        closing?.let(main::removeCallbacks)
        closing = null
    }

    override fun stop() {
        cancelClosing()
        if (player == null) return
        detachFrame()
        player = null
        owner.onDrawn = null
        renderedFrames?.stop()
        renderedFrames = null
        lease?.close()
        lease = null
        closeReader()
        decodeThread?.quitSafely()
        decodeThread = null
        filePlayers.release()
    }
}

private val IDLE_PLAYER_KEPT = 10.seconds

private val FilePlayer.loop: SharedLoop? get() = engine as? SharedLoop

private object SharedLoops {
    private val main = Handler(Looper.getMainLooper())

    private fun loopOf(players: MediaPlayers, file: String): SharedLoop {
        val shared = players.of(file)
        return shared.loop ?: SharedLoop(shared).also { loop ->
            shared.engine = loop
            shared.onIdle = { rest(players, file) }
            shared.onRewind = {
                shared.frame = null
                loop.player?.apply {
                    pause()
                    seekTo(0)
                }
            }
        }
    }

    fun join(players: MediaPlayers, file: String): PlayerShare {
        loopOf(players, file).cancelClosing()
        return PlayerShare(players, file)
    }

    suspend fun lend(context: Context, players: MediaPlayers, file: String, asker: Any, onError: (Throwable) -> Unit): LentLoop? {
        players.awaitTurn(file, asker)
        return lendNow(context, players, file, asker, onError)
    }

    suspend fun lendUnheld(context: Context, players: MediaPlayers, file: String, onError: (Throwable) -> Unit): LentLoop? =
        if (players[file]?.held == true) null else lendNow(context, players, file, null, onError)

    // An owner already holds the file as a taker; without one the lent loop takes it before its first suspension, so a check of the caller holds until the take.
    private suspend fun lendNow(context: Context, players: MediaPlayers, file: String, owner: Any?, onError: (Throwable) -> Unit): LentLoop? {
        val loop = loopOf(players, file)
        loop.cancelClosing()
        val shared = players.of(file)
        val lent = LentLoop { lent ->
            loop.player?.apply {
                hearsAudioTrack(false)
                volume = 0f
            }
            if (owner == null) players.leave(file, lent)
        }
        if (owner == null) shared.take(lent)
        try {
            loop.started(context, players, file, onError)
        } catch (cancelled: CancellationException) {
            lent.handBack()
            throw cancelled
        }
        val player = loop.lendable ?: return null.also { lent.handBack() }
        lent.player = player
        player.hearsAudioTrack(true)
        return lent
    }

    private fun rest(players: MediaPlayers, file: String) {
        val loop = players[file]?.loop ?: return
        val player = loop.player
        if (player == null) {
            close(players, file)
        } else {
            player.pause()
            loop.cancelClosing()
            loop.closing = Runnable { close(players, file) }.also { main.postDelayed(it, IDLE_PLAYER_KEPT.inWholeMilliseconds) }
        }
    }

    fun closeOneIdle(players: MediaPlayers) {
        val idle = players.idle() ?: return
        close(players, idle.file)
    }

    private fun close(players: MediaPlayers, file: String) {
        if (players[file]?.held == false) players.drop(file)
    }
}

// A taker plays and pauses the file while it holds it; once it is handed back a loop plays it again. Leaving the screen
// while resumed does not pause the loop: a holder may carry it on, and the loop pauses when it rests unheld.
@OptIn(UnstableApi::class)
@Composable
@Suppress("ktlint:compose:modifier-reused-check", "ktlint:compose:modifier-without-default-check", "ktlint:compose:parameter-naming")
internal fun FileClipVideo(file: String, limit: Duration?, playback: ClipPlayback, modifier: Modifier, steer: ClipSteer?) {
    val players = mediaHost().store.players
    val share = remember(players, file) { SharedLoops.join(players, file) }
    val shared = share.shared
    val loop = shared.loop
    if (loop != null) {
        LoopRuns(file, loop, limit.takeIf { steer == null }, playback.onEnded, playback.onFailed)
        if (steer != null) SteeredLoop(share, loop.shown, limit, playback, steer)
        loop.player?.let { PlayWhileResumed(it, shared) }
    }
    FileFrameBox(file, playback.cover, modifier)
}

@Composable
private fun PlayWhileResumed(player: ExoPlayer, shared: FilePlayer) {
    // A steered place takes the file in an effect of the same pass, after `taken` was read as a key.
    LifecycleResumeEffect(player, shared.taken) {
        if (!shared.taken) {
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.play()
        }
        onPauseOrDispose { if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) player.pause() }
    }
}

@Composable
private fun LoopRuns(file: String, loop: SharedLoop, limit: Duration?, onEnd: () -> Unit, onFail: () -> Unit) {
    val context = LocalContext.current
    val logWarn = LocalLogWarn.current
    val players = mediaHost().store.players
    val ended by rememberUpdatedState(onEnd)
    val failed by rememberUpdatedState(onFail)
    LaunchedEffect(loop) {
        withFrameNanos {}
        loop.started(context, players, file) { logWarn.clipPlaybackFailed(file, it) }
    }
    LaunchedEffect(loop) {
        snapshotFlow { loop.failed }.first { it }
        failed()
    }
    LaunchedEffect(loop, limit) {
        if (limit == null) return@LaunchedEffect
        snapshotFlow { loop.player }.first { it != null }
        delay(limit)
        val pass = loop.passes
        snapshotFlow { loop.passes }.first { it != pass }
        ended()
    }
}

internal class LentLoop(private val back: (LentLoop) -> Unit) {
    lateinit var player: ExoPlayer

    fun handBack() = back(this)
}

internal suspend fun lendLoop(context: Context, players: MediaPlayers, file: String, asker: Any, onError: (Throwable) -> Unit): LentLoop? =
    SharedLoops.lend(context, players, file, asker, onError)

internal suspend fun lendUnheldLoop(context: Context, players: MediaPlayers, file: String, onError: (Throwable) -> Unit): LentLoop? =
    SharedLoops.lendUnheld(context, players, file, onError)

private fun Tracks.videoFormat(): Format? = groups.firstNotNullOfOrNull { group ->
    if (group.type != C.TRACK_TYPE_VIDEO) return@firstNotNullOfOrNull null
    (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
}

private fun ExoPlayer.hearsAudioTrack(on: Boolean) {
    trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !on).build()
}

actual fun playingLoop(players: MediaPlayers, file: String): LoopFrame? =
    players[file]?.takeIf { it.sharers.isNotEmpty() }?.loop?.player?.let { player -> LoopFrame(player.currentPosition.milliseconds, null) }
