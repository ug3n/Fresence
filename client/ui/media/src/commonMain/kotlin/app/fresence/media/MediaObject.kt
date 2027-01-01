@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
    private var ownPosition by mutableStateOf(Duration.ZERO)
    private var ownLength by mutableStateOf(Duration.ZERO)
    private var seeks = 0
    private var source by mutableStateOf<Pair<MediaPlayers, String>?>(null)

    // Apart from the place, which moves on every frame.
    private val fileLength by derivedStateOf { leftOff()?.length }

    var position: Duration
        get() = withFile()?.at ?: ownPosition
        set(value) {
            ownPosition = value
        }
    var length: Duration
        get() = fileLength?.takeIf { phase is ClipPhase.Playing } ?: ownLength
        set(value) {
            ownLength = value
        }

    // While it plays, a clip stands where the player of its file does.
    fun follows(players: MediaPlayers, file: String) {
        source = players to file
    }

    private fun leftOff(): LeftOff? = source?.let { (players, file) -> players.leftOff(file) }?.takeIf { it.length > Duration.ZERO }

    private fun withFile(): LeftOff? = if (phase is ClipPhase.Playing) leftOff() else null

    fun on(event: ClipEvent) {
        withFile()?.let {
            ownPosition = it.at
            ownLength = it.length
        }
        if (event is ClipEvent.Restarted) source?.let { (players, file) -> players.replaysFrom(file, event.at) }
        phase = phase.on(event)
    }

    fun nextSeek(): Int = ++seeks
}

class LeftOff(val at: Duration, val length: Duration)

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
    var at by mutableStateOf(Duration.ZERO)
    var length by mutableStateOf(Duration.ZERO)
    var rotation = 0
    var engine: FileEngine? = null
    var onIdle: (() -> Unit)? = null
    var ended by mutableStateOf(false)
    var onRewind: (() -> Unit)? = null
    var onDrawn: ((ImageBitmap) -> Unit)? = null

    val taken: Boolean get() = takers.isNotEmpty()
    val held: Boolean get() = taken || sharers.isNotEmpty()

    fun shows(shown: ImageBitmap, position: Duration, total: Duration = length) {
        frame = shown
        at = position
        length = total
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
            player.frame?.let { closedFrames[file] = ClosedFrame(it, player.at, player.length, player.rotation, ended) }
        }
        players -= file
    }

    fun of(file: String): FilePlayer = players.getOrPut(file) {
        if (closedFrames[file]?.ended == true) closedFrames.remove(file)
        FilePlayer(file).also { player ->
            closedFrames[file]?.let {
                player.at = it.at
                player.length = it.length
            }
        }
    }

    // An ended player stands at its end until a new run draws; a replay is already at its own start.
    fun replaysFrom(file: String, at: Duration) {
        players[file]?.takeIf { it.ended }?.at = at
    }

    // Null for a clip that ran to its end.
    fun leftOff(file: String): LeftOff? {
        val player = players[file] ?: return closedFrames[file]?.takeUnless { it.ended }?.let { LeftOff(it.at, it.length) }
        return LeftOff(player.at, player.length).takeUnless { player.ended }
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
        player.at = Duration.ZERO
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
        return get(id).also { if (file != null) it.follows(players, file) }
    }
}

class StillDrawing {
    var pending = 0
        internal set
    var failed = 0
        internal set

    /** For what is needed only once it is drawn: it counts from [PictureWait.begin], not from composition. */
    fun waitOnDraw() = PictureWait(this)
}

class PictureWait internal constructor(private val drawing: StillDrawing) : RememberObserver {
    private var counted = false
    private var arrived = false

    override fun onRemembered() = begin()

    fun begin() {
        if (arrived || counted) return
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

// One per window: the players and objects that every host of a clip shares, and the opened viewer's mute.
@Stable
class MediaHost(val decoder: ClipDecoder? = null, val still: StillDrawing? = null) {
    val store = MediaStore()
    var muted by mutableStateOf(false)
    var seekReportLimit: Duration? = null
}

private class ClosedFrame(val image: ImageBitmap, val at: Duration, val length: Duration, val rotation: Int, val ended: Boolean)

private const val KEPT_CLOSED_FRAMES = 4

val LocalMediaHost = staticCompositionLocalOf<MediaHost?> { null }

// A host outside any provider gets a store of its own: no flight or frame is shared with other hosts.
@Composable
fun mediaHost(): MediaHost = LocalMediaHost.current ?: remember { MediaHost() }
