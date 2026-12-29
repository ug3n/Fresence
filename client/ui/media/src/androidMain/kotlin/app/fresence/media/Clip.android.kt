package app.fresence.media

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioFocusRequestCompat
import androidx.media3.common.audio.AudioManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

const val ASSET_FILE_PREFIX = "file:///android_asset/"
private const val CONTENT_URI_PREFIX = "content://"

internal fun clipUri(file: String): String = when {
    file.startsWith(ASSET_FILE_PREFIX) -> "asset:///${file.removePrefix(ASSET_FILE_PREFIX)}"
    file.startsWith(CONTENT_URI_PREFIX) -> file
    else -> File(file).toURI().toString()
}

internal val clipAudio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

internal fun ExoPlayer.loopSilently() {
    setAudioAttributes(clipAudio, false)
    volume = 0f
    repeatMode = Player.REPEAT_MODE_ONE
}

// ExoPlayer asks USAGE_MEDIA for permanent AUDIOFOCUS_GAIN, which stops the music app; this one only lowers it while a clip is heard.
@OptIn(UnstableApi::class)
private class TransientAudioFocus(context: Context, private val player: Player) : Player.Listener {
    private val audioManager = AudioManagerCompat.getAudioManager(context)
    private val request = AudioFocusRequestCompat.Builder(AudioManagerCompat.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(clipAudio)
        .setOnAudioFocusChangeListener(::changed)
        .build()
    private var held = false
    private var wanted = false
    private var pausedByLoss = false
    private var ducked = false
    private var volume = player.volume

    init {
        player.addListener(this)
    }

    override fun onEvents(player: Player, events: Player.Events) = sync()

    fun volume(value: Float) {
        volume = value
        player.volume = if (ducked) value * DUCK_VOLUME else value
        sync()
    }

    fun playing(value: Boolean) {
        wanted = value
        if (!value) pausedByLoss = false
        sync()
        if (wanted && !pausedByLoss) player.play() else player.pause()
    }

    fun release() {
        player.removeListener(this)
        wanted = false
        pausedByLoss = false
        sync()
    }

    private fun changed(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                pausedByLoss = pausedByLoss || wanted && player.playWhenReady
                player.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
                player.volume = volume * DUCK_VOLUME
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val resume = pausedByLoss && wanted
                pausedByLoss = false
                ducked = false
                player.volume = volume
                if (resume) player.play()
                sync()
            }
        }
    }

    private fun sync() {
        val heard = volume > 0f && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        val needsFocus = wanted && player.playbackState.isActive() && heard
        if (needsFocus == held) return
        if (!needsFocus) {
            held = false
            ducked = false
            player.volume = volume
            AudioManagerCompat.abandonAudioFocusRequest(audioManager, request)
            if (pausedByLoss && wanted && volume == 0f) {
                pausedByLoss = false
                player.play()
            }
        } else {
            held = true
            if (AudioManagerCompat.requestAudioFocus(audioManager, request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                held = false
                wanted = false
                player.pause()
            }
        }
    }
}

private const val DUCK_VOLUME = 0.2f

private fun Int.isActive() = this == Player.STATE_BUFFERING || this == Player.STATE_READY

actual val ClipVideoSeeks = true

actual val ClipVideoCovers = true

@Composable
@Suppress("ktlint:compose:parameter-naming", "ktlint:standard:max-line-length")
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
) {
    val steers = sound || onProgress != null || pausedAt != null || seek != null || startAt != Duration.ZERO
    val startsOnLoop = startAt == Duration.ZERO
    val playback = ClipPlayback(onEnded, onEnded, onProgress, pausedAt, startAt, cover, seek = seek, onSeeked = onSeeked, startsOnLoop = startsOnLoop)
    FileClipVideo(file, limit, playback, modifier, ClipSteer(sound, muted = false, held = null).takeIf { steers })
}

@Composable
actual fun HeldClipVideo(player: ClipPlayer, playback: ClipPlayback, modifier: Modifier) =
    FileClipVideo(player.file, null, playback, modifier, ClipSteer(sound = true, muted = mediaHost().muted, held = player))

internal class ClipSteer(val sound: Boolean, val muted: Boolean, val held: ClipPlayer?)

@Composable
actual fun PreparedClip(player: ClipPlayer) {
    val context = LocalContext.current
    val logWarn = LocalLogWarn.current
    val players = mediaHost().store.players
    LaunchedEffect(player) {
        val engine = player.lend {
            val lent = lendUnheldLoop(context, players, player.file) { logWarn.clipPlaybackFailed(player.file, it) }
            lent?.let { ExoEngine(context, it) }
        } as? ExoEngine
        engine?.focus?.volume(0f)
    }
}

// Every holder of a file plays the file's one player: it borrows the shared loop and hands it back when it leaves.
private class ExoEngine(context: Context, private val lent: LentLoop) : ClipEngine {
    val player: ExoPlayer = lent.player
    val focus = TransientAudioFocus(context, player)

    override fun release() {
        focus.release()
        lent.handBack()
    }
}

@Suppress("LongParameterList")
private suspend fun lentEngine(
    context: Context,
    players: MediaPlayers,
    file: String,
    startAt: Duration,
    startsOnLoop: Boolean,
    asker: Any,
    onError: (Throwable) -> Unit,
): ExoEngine? {
    val lent = lendLoop(context, players, file, asker, onError) ?: return null
    if (!startsOnLoop) lent.player.seekTo(startAt.inWholeMilliseconds)
    return ExoEngine(context, lent)
}

private suspend fun ClipPlayer.lentEngine(
    context: Context,
    players: MediaPlayers,
    startAt: Duration,
    startsOnLoop: Boolean,
    asker: Any,
    onError: (Throwable) -> Unit,
): ExoEngine? = lend { lentEngine(context, players, file, startAt, startsOnLoop, asker, onError) } as? ExoEngine

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun SteeredLoop(share: PlayerShare, shownFrame: ShownFrame, limit: Duration?, playback: ClipPlayback, steer: ClipSteer) {
    val shared = share.shared
    val file = shared.file
    DisposableEffect(shared, share) {
        shared.take(share)
        onDispose { shared.untake(share) }
    }
    val engine = rememberSteeredEngine(share, steer.held, playback) ?: return
    val pausedAt = playback.seek?.at ?: playback.pausedAt
    PlayerSound(engine, steer.sound, steer.muted)
    PlayerProgress(engine.player, limit, playback)
    PauseOrEnd(engine, pausedAt, playback)
    SeekSteer(file, engine, shownFrame, playback)
    PauseSteer(engine, shownFrame, paused = pausedAt != null, held = steer.held != null, onProgress = playback.onProgress)
}

@Composable
private fun rememberSteeredEngine(share: PlayerShare, held: ClipPlayer?, playback: ClipPlayback): ExoEngine? {
    val file = share.shared.file
    val context = LocalContext.current
    val logWarn = LocalLogWarn.current
    val failed by rememberUpdatedState(playback.onFailed)
    val start by rememberUpdatedState(playback.startAt)
    val startsOnLoop by rememberUpdatedState(playback.startsOnLoop)
    val players = mediaHost().store.players
    var built by remember(file, held) { mutableStateOf(held?.engine as? ExoEngine) }
    LaunchedEffect(file, held) {
        if (built != null) return@LaunchedEffect
        val onError = { error: Throwable -> logWarn.clipPlaybackFailed(file, error) }
        val engine = if (held != null) {
            held.lentEngine(context, players, start, startsOnLoop, share, onError)
        } else {
            lentEngine(context, players, file, start, startsOnLoop, share, onError)
        }
        if (engine == null) return@LaunchedEffect failed()
        built = engine
        if (held != null) return@LaunchedEffect
        try {
            awaitCancellation()
        } finally {
            engine.release()
        }
    }
    return built
}

@Composable
private fun PlayerSound(engine: ExoEngine, sound: Boolean, muted: Boolean) {
    val player = engine.player
    LaunchedEffect(player, sound, muted) {
        player.repeatMode = if (sound) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        engine.focus.volume(if (sound && !muted) 1f else 0f)
    }
}

@Composable
private fun PlayerProgress(player: ExoPlayer, limit: Duration?, playback: ClipPlayback) {
    val onProgress = playback.onProgress
    val ended by rememberUpdatedState(playback.onEnded)
    val progressed by rememberUpdatedState(onProgress)
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                progressed?.let { player.reportProgress(it) }
                if (state == Player.STATE_ENDED) ended()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                progressed?.let { player.reportProgress(it) }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, limit) {
        if (limit == null) return@LaunchedEffect
        delay(limit)
        player.repeatMode = Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(player, onProgress != null, playing) {
        progressed?.let { player.reportProgress(it) }
        while (playing && progressed != null) {
            awaitDrawn()
            progressed?.let { player.reportProgress(it) }
        }
    }
}

@Composable
private fun PauseOrEnd(engine: ExoEngine, pausedAt: Duration?, playback: ClipPlayback) {
    val player = engine.player
    val ended by rememberUpdatedState(playback.onEnded)
    LaunchedEffect(player, pausedAt) {
        when {
            pausedAt != null -> engine.focus.playing(false)
            player.playbackState == Player.STATE_ENDED -> ended()
        }
    }
}

@Composable
private fun SeekSteer(file: String, engine: ExoEngine, shownFrame: ShownFrame, playback: ClipPlayback) {
    val player = engine.player
    SeekReport(file, playback.seek, playback.onSeeked, SeekReportLimit) { request ->
        val target = request.at
        val atTarget = { frame: ShownFrame.Shown? -> frame != null && (frame.at - target).absoluteValue <= SeekFrameSlack }
        val there = !player.isPlaying && player.currentPosition.milliseconds == target && atTarget(shownFrame.lastReleased)
        engine.focus.playing(false)
        val releasedBefore = shownFrame.lastReleased
        val updatesBefore = shownFrame.updates
        player.seekTo(target.inWholeMilliseconds)
        if (!there) {
            snapshotFlow { shownFrame.lastReleased.takeIf { it !== releasedBefore && atTarget(it) && shownFrame.updates > updatesBefore } }.first { it != null }
        }
        awaitDrawn()
    }
}

@Composable
private fun PauseSteer(engine: ExoEngine, shownFrame: ShownFrame, paused: Boolean, held: Boolean, onProgress: ((Duration, Duration) -> Unit)?) {
    val player = engine.player
    val progressed by rememberUpdatedState(onProgress)
    val settle = {
        val at = shownFrame.at
        if (at != null && player.duration > 0 && player.playbackState != Player.STATE_ENDED) progressed?.invoke(at, player.duration.milliseconds)
    }
    // Frames the player released before the pause still reach the texture after it; the position is reported once they stopped.
    LaunchedEffect(player, paused) {
        if (!paused || !held) return@LaunchedEffect
        settle()
        withTimeoutOrNull(PauseSettle) { snapshotFlow { shownFrame.latest }.collect { settle() } }
    }
    LifecycleResumeEffect(player, paused) {
        if (!paused) engine.focus.playing(true)
        onPauseOrDispose {
            val passedOn = !paused && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (!passedOn) engine.focus.playing(false)
        }
    }
}

// The texture reports the release time of the frame it holds; the player reports each frame's release time and position.
internal class ShownFrame {
    private val released = LinkedHashMap<Long, Duration>()

    class Shown(val at: Duration)

    var latest by mutableStateOf<Shown?>(null)
        private set

    val at get() = latest?.at

    var lastReleased by mutableStateOf<Shown?>(null)
        private set

    var updates by mutableIntStateOf(0)
        private set

    fun released(releaseTimeNs: Long, position: Duration) {
        released[releaseTimeNs] = position
        lastReleased = Shown(position)
        if (released.size > RELEASED_FRAMES_KEPT) released.remove(released.keys.first())
    }

    fun shown(timestampNs: Long) {
        updates++
        released[timestampNs]?.let { latest = Shown(it) }
    }
}

private const val RELEASED_FRAMES_KEPT = 8

private val SeekReportLimit = 500.milliseconds

private val SeekFrameSlack = 100.milliseconds

private val PauseSettle = 250.milliseconds

private fun Player.reportProgress(onProgress: (position: Duration, length: Duration) -> Unit) {
    if (duration > 0) onProgress(currentPosition.milliseconds, duration.milliseconds)
}
