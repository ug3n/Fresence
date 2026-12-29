@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Duration

@Stable
class MediaObject(val id: String) {
    var phase: ClipPhase by mutableStateOf(ClipPhase.Playing(Duration.ZERO))
    var position by mutableStateOf(Duration.ZERO)
    var length by mutableStateOf(Duration.ZERO)
    private var seeks = 0

    fun on(event: ClipEvent) {
        phase = phase.on(event)
    }

    fun nextSeek(): Int = ++seeks
}

// What decodes a file. After stop the player's frame is its own, never a buffer the engine takes back.
fun interface FileEngine {
    fun stop()
}

// One player per file. Sharers draw what it shows; the taker, the first of the takers, gets its sound and controls.
@Stable
class FilePlayer(val file: String) {
    val sharers = mutableStateListOf<Any>()
    private val takers = mutableStateListOf<Any>()
    val taker: Any? get() = takers.firstOrNull()
    val shownBy: Any? get() = takers.firstOrNull { it in sharers } ?: sharers.lastOrNull()
    var frame by mutableStateOf<ImageBitmap?>(null)
    var at: Duration = Duration.ZERO
    var rotation = 0
    var engine: FileEngine? = null
    var onIdle: (() -> Unit)? = null
    var ended by mutableStateOf(false)
    var onRewind: (() -> Unit)? = null
    var onDrawn: ((ImageBitmap) -> Unit)? = null

    val taken: Boolean get() = takers.isNotEmpty()
    val held: Boolean get() = taken || sharers.isNotEmpty()

    fun shows(shown: ImageBitmap, position: Duration) {
        frame = shown
        at = position
    }

    fun take(host: Any) {
        if (host !in takers) takers += host
    }

    fun untake(host: Any) {
        takers -= host
    }

    fun leave(host: Any) {
        sharers -= host
        takers -= host
    }
}

// The last frame of a file and its position outlive the player together: what a still draws is where the next player starts.
class MediaPlayers {
    private val players = mutableStateMapOf<String, FilePlayer>()
    private val idleOrder = mutableListOf<String>()
    private val closedFrames = RecentCache<String, ClosedFrame>(KEPT_CLOSED_FRAMES)

    operator fun get(file: String): FilePlayer? = players[file]

    fun frame(file: String): ImageBitmap? = players[file]?.frame ?: closedFrames[file]?.image

    fun rotation(file: String): Int = players[file]?.takeIf { it.frame != null }?.rotation ?: closedFrames[file]?.rotation ?: 0

    private fun close(file: String) {
        players[file]?.let { player ->
            val ended = player.ended
            player.engine?.stop()
            player.frame?.let { closedFrames[file] = ClosedFrame(it, player.at, player.rotation, ended) }
        }
        players -= file
    }

    fun of(file: String): FilePlayer = players.getOrPut(file) {
        if (closedFrames[file]?.ended == true) closedFrames.remove(file)
        FilePlayer(file).also { it.at = closedFrames[file]?.at ?: Duration.ZERO }
    }

    fun share(file: String, host: Any): FilePlayer = of(file).also { if (host !in it.sharers) it.sharers += host }

    fun take(file: String, host: Any): FilePlayer = of(file).also { it.take(host) }

    suspend fun awaitTurn(file: String, host: Any) {
        snapshotFlow { players[file]?.taker === host }.first { it }
    }

    fun leave(file: String, host: Any) {
        val player = players[file] ?: return
        player.leave(host)
        if (player.held) return
        val idle = player.onIdle
        if (idle == null) close(file) else idle()
    }

    // A run that ended keeps its player on the last frame until a place that plays the file again rewinds it.
    fun rewindEnded(file: String) {
        if (closedFrames[file] != null) {
            closedFrames.remove(file)
            players[file]?.takeIf { it.frame == null }?.let { it.at = Duration.ZERO }
        }
        val player = players[file]?.takeIf { it.ended } ?: return
        player.ended = false
        player.onRewind?.invoke()
    }

    fun drop(file: String) = close(file)

    fun idle(): FilePlayer? = players.values.firstOrNull { !it.held && it.engine != null }

    fun keepIdle(file: String, kept: Int) {
        idleOrder -= file
        idleOrder += file
        idleOrder.retainAll { players[it]?.held == false }
        while (idleOrder.size > kept) close(idleOrder.removeAt(0))
    }
}

// Joined while composing, so a place that comes in the pass another leaves keeps the file's player held.
class PlayerShare(private val players: MediaPlayers, private val file: String) : RememberObserver {
    val shared: FilePlayer = players.share(file, this)

    override fun onRemembered() = Unit

    override fun onForgotten() = players.leave(file, this)

    override fun onAbandoned() = players.leave(file, this)
}

class MediaStore {
    private val objects = HashMap<String, MediaObject>()
    val players = MediaPlayers()

    operator fun get(id: String): MediaObject = objects.getOrPut(id) { MediaObject(id) }

    // A clip whose viewer closed, or that failed, opens anew; an ended one waits for a replay while its file's player stays ended.
    fun open(id: String, file: String?): MediaObject {
        val kept = objects[id]?.phase
        val ended = kept is ClipPhase.Ended && file?.let { players[it]?.ended } == true
        if (kept is ClipPhase.Suspended || kept == ClipPhase.Failed || kept is ClipPhase.Ended && !ended) objects.remove(id)
        return get(id)
    }
}

class StillDrawing {
    var pending = 0
        internal set
    var failed = 0
        internal set
}

class PictureWait internal constructor(private val drawing: StillDrawing) : RememberObserver {
    private var counted = false
    private var arrived = false

    override fun onRemembered() {
        if (arrived) return
        counted = true
        drawing.pending++
    }

    override fun onForgotten() = arrived()

    override fun onAbandoned() = Unit

    fun arrived() {
        arrived = true
        if (!counted) return
        counted = false
        drawing.pending--
    }

    fun failed() {
        drawing.failed++
        arrived()
    }
}

@Composable
fun rememberPictureWait(data: Any): PictureWait? {
    val drawing = LocalMediaHost.current?.still ?: return null
    return remember(drawing, data) { PictureWait(drawing) }
}

private const val UNMUTED_LEVEL = 0.5f

@Stable
class Loudness(val adjustable: Boolean = false, muted: Boolean = false, level: Float = 1f) {
    var muted by mutableStateOf(muted)
    var level by mutableFloatStateOf(level.coerceIn(0f, 1f))
        private set

    val silent: Boolean get() = muted || level == 0f
    val shown: Float get() = if (muted) 0f else level

    // Cubed, as PulseAudio does: a straight factor crowds the audible change into the bottom of the slider.
    val gain: Float get() = level * level * level
    val heard: Float get() = if (muted) 0f else gain

    fun set(to: Float) {
        level = to.coerceIn(0f, 1f)
        muted = false
    }

    fun toggle() {
        val unmute = silent
        muted = !unmute
        if (unmute && level == 0f) level = UNMUTED_LEVEL
    }
}

// One per window: the players and objects that every host of a clip shares, and the opened viewer's mute.
@Stable
class MediaHost(val decoder: ClipDecoder? = null, val still: StillDrawing? = null, val loudness: Loudness = Loudness()) {
    val store = MediaStore()
    var muted: Boolean
        get() = loudness.silent
        set(value) {
            loudness.muted = value
        }
    var seekReportLimit: Duration? = null
}

private class ClosedFrame(val image: ImageBitmap, val at: Duration, val rotation: Int, val ended: Boolean)

private const val KEPT_CLOSED_FRAMES = 4

val LocalMediaHost = staticCompositionLocalOf<MediaHost?> { null }

// A host outside any provider gets a store of its own: no flight or frame is shared with other hosts.
@Composable
fun mediaHost(): MediaHost = LocalMediaHost.current ?: remember { MediaHost() }
