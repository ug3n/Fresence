@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.media

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import app.fresence.uikit.attempt
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val BYTES_PER_PIXEL = 4
private const val SILENT_DECODERS = 2
private const val KEPT_IDLE_PLAYERS = 4
private val SeekReportLimit = 500.milliseconds

private class DecodedFrame(val count: Int, val at: Duration?)

// Compose Desktop keeps composing and running LaunchedEffects while a Window is hidden
// (tray) or minimized, so ClipVideo needs this pushed down explicitly to stop decoding.
val LocalWindowVisible = compositionLocalOf { true }

class DecoderSlots(limit: Int) {
    private val free = Semaphore(limit)

    suspend fun <T> withSlot(block: suspend () -> T): T? {
        if (!free.tryAcquire()) return null
        try {
            return block()
        } finally {
            free.release()
        }
    }
}

private val silentDecoders = DecoderSlots(SILENT_DECODERS)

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
    FileClipVideo(file, limit, playback, modifier, steers, sound, muted = false)
}

@Composable
actual fun HeldClipVideo(player: ClipPlayer, playback: ClipPlayback, modifier: Modifier) =
    FileClipVideo(player.file, null, playback, modifier, steers = true, sound = true, muted = mediaHost().muted) { player.frames++ }

private class LoopRun : FileEngine {
    val decoding = Mutex()
    var passes by mutableIntStateOf(0)
    var stopped by mutableStateOf(false)

    override fun stop() = Unit
}

private val FilePlayer.loop: LoopRun get() = engine as LoopRun

private fun FilePlayer.played(shown: ImageBitmap, position: Duration) {
    if (position < at) loop.passes++
    shows(shown, position)
}

actual fun playingLoop(players: MediaPlayers, file: String): LoopFrame? = players[file]?.let { player -> player.frame?.let { LoopFrame(player.at, it) } }

private fun joinFile(players: MediaPlayers, file: String): PlayerShare = PlayerShare(players, file).also {
    val player = it.shared
    if (player.engine != null) return@also
    player.engine = LoopRun()
    player.onIdle = { players.keepIdle(file, KEPT_IDLE_PLAYERS) }
    player.onRewind = {
        player.at = Duration.ZERO
        player.frame = null
    }
}

private class StartAt(private var at: Duration?) {
    fun take(): Duration? = at.also { at = null }
}

// One decoder run per file: the place that takes the file, else the one that joined last, drives it from the file's position
// once the run it takes over has stopped.
@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:compose:parameter-naming", "ktlint:standard:max-line-length")
private fun FileClipVideo(
    file: String,
    limit: Duration?,
    playback: ClipPlayback,
    modifier: Modifier,
    steers: Boolean,
    sound: Boolean,
    muted: Boolean,
    onFrame: () -> Unit = {},
) {
    val ambient = mediaHost()
    val cover = playback.cover
    val seek = playback.seek
    val share = remember(ambient, file) { joinFile(ambient.store.players, file) }
    val shared = share.shared
    val loop = shared.loop
    val start = remember(share) { Snapshot.withoutReadObservation { StartAt(playback.startAt.takeIf { steers && !playback.startsOnLoop }) } }
    DisposableEffect(shared, steers) {
        if (steers) shared.take(share)
        onDispose { shared.untake(share) }
    }
    var decoded by remember(file) { mutableStateOf(DecodedFrame(0, null)) }
    SeekReport(file, seek, playback.onSeeked, SeekReportLimit) { request ->
        val before = decoded
        if (before.at != request.at) snapshotFlow { decoded }.first { it.count > before.count && it.at == request.at }
        awaitDrawn()
    }
    val box = remember { MutableStateFlow(IntSize.Zero) }
    val steer = DecodeSteer(limit, steers, sound, muted, box)
    DecodeRun(share, start, steer, playback, onDecode = { position -> decoded = DecodedFrame(decoded.count + 1, position) }, onFrame = onFrame)
    LoopEnd(loop, limit, steers, playback)
    Spacer(modifier.onSizeChanged { box.value = it }.fileFrame(file, cover))
}

private class DecodeSteer(val limit: Duration?, val steers: Boolean, val sound: Boolean, val muted: Boolean, val box: MutableStateFlow<IntSize>)

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun DecodeRun(share: PlayerShare, start: StartAt, steer: DecodeSteer, playback: ClipPlayback, onDecode: (Duration) -> Unit, onFrame: () -> Unit) {
    val shared = share.shared
    val loop = shared.loop
    val file = shared.file
    val limit = steer.limit
    val sound = steer.sound
    val box = steer.box
    val logWarn = LocalLogWarn.current
    val ended by rememberUpdatedState(playback.onEnded)
    val failed by rememberUpdatedState(playback.onFailed)
    val progressed by rememberUpdatedState(playback.onProgress)
    val paused by rememberUpdatedState(playback.seek != null || playback.pausedAt != null)
    val asked by rememberUpdatedState(playback.seek)
    val steered by rememberUpdatedState(steer.steers)
    val decodedOne by rememberUpdatedState(onDecode)
    val framed by rememberUpdatedState(onFrame)
    val windowVisible = LocalWindowVisible.current
    val decoder = mediaHost().decoder
    val silenced = remember { MutableStateFlow(steer.muted) }
    SideEffect { silenced.value = steer.muted }
    val drives = shared.shownBy === share
    LaunchedEffect(shared, drives, sound, windowVisible, decoder) {
        if (!drives || !windowVisible) return@LaunchedEffect
        val ran = loop.decoding.withLock {
            shared.ended = false
            loop.stopped = false
            val seeking = MutableStateFlow((start.take() ?: shared.at).takeIf { it > Duration.ZERO })
            val show: (ImageBitmap, Duration, Duration) -> Unit = { frame, position, length ->
                seeking.value = null
                shared.played(frame, position)
                decodedOne(position)
                framed()
                progressed?.invoke(position, length)
            }
            decoder?.let {
                attempt {
                    if (!steered) return@attempt decoder.playSilent(file, seeking, silenced, box, show)
                    decoder.playFollowing({ Hold(asked, paused) }, shared, seeking, sound, limit, silenced, box, show)
                    true
                }
            }
        }
        val failure = ran?.exceptionOrNull()
        when {
            failure != null -> {
                logWarn.clipPlaybackFailed(file, failure)
                failed()
            }
            ran?.getOrNull() == false -> Unit
            !steered -> loop.stopped = true
            else -> {
                shared.ended = true
                snapshotFlow { paused }.first { !it }
                ended()
            }
        }
    }
}

@Composable
private fun LoopEnd(loop: LoopRun, limit: Duration?, steers: Boolean, playback: ClipPlayback) {
    val ended by rememberUpdatedState(playback.onEnded)
    LaunchedEffect(loop, steers) {
        if (steers) return@LaunchedEffect
        snapshotFlow { loop.stopped }.first { it }
        ended()
    }
    LaunchedEffect(loop, limit, steers) {
        if (limit == null || steers) return@LaunchedEffect
        delay(limit)
        val pass = loop.passes
        snapshotFlow { loop.passes }.first { it != pass }
        ended()
    }
}

private class Hold(val seek: SeekRequest?, val paused: Boolean)

private val ClipDecoder.decodesOn get() = playsOn ?: Dispatchers.IO

private suspend fun ClipDecoder.playSilent(
    file: String,
    seeking: StateFlow<Duration?>,
    muted: StateFlow<Boolean>,
    box: StateFlow<IntSize>,
    show: (ImageBitmap, Duration, Duration) -> Unit,
): Boolean = withContext(decodesOn) {
    silentDecoders.withSlot { play(file, sound = false, limit = null, seeking, MutableStateFlow(null), muted, box, show) } != null
}

// The player's position moves to a target as it is sent, before the decoder shows it, as ExoPlayer's does.
private suspend fun ClipDecoder.playFollowing(
    hold: () -> Hold,
    player: FilePlayer,
    seeking: StateFlow<Duration?>,
    sound: Boolean,
    limit: Duration?,
    muted: StateFlow<Boolean>,
    box: StateFlow<IntSize>,
    show: (ImageBitmap, Duration, Duration) -> Unit,
) = coroutineScope {
    val held = MutableStateFlow<Duration?>(null)
    val lastSeek = MutableStateFlow<SeekRequest?>(null)
    fun send(now: Hold, seekingTo: Duration?) {
        now.seek?.let { lastSeek.value = it }
        // A paused clip keeps what it holds: a late frame of an earlier target moves player.at back.
        val to = now.seek?.at ?: if (now.paused) held.value ?: player.at else seekingTo
        to?.let { player.at = it }
        held.value = to
    }
    send(hold(), seeking.value)
    val following = launch { combine(snapshotFlow(hold), seeking, ::Pair).collect { (now, seekingTo) -> send(now, seekingTo) } }
    withContext(decodesOn) { play(player.file, sound, limit, held, lastSeek, muted, box, show) }
    following.cancel()
}

@Composable
actual fun PreparedClip(player: ClipPlayer) {
    val decoder = mediaHost().decoder ?: return
    LaunchedEffect(player) { withContext(decoder.decodesOn) { runCatching { decoder.prepare(player.file) } } }
}
