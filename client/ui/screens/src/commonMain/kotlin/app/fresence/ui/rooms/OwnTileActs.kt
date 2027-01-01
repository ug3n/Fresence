package app.fresence.ui.rooms

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.fresence.card.scene.TileActs
import app.fresence.card.scene.TileSpot
import app.fresence.media.LogError
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.knob
import app.fresence.ui.rooms.link.TileLinkAsk
import app.fresence.uikit.attempt
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal object NoActs : TileActs {
    override fun allows(tile: String) = false

    override fun act(tile: String, tap: Tap) = Unit
}

/** Where a card finds the pictures of the canvas tiles it shows. */
internal interface DrawnCanvases : TileActs {
    val canvases: Map<CanvasSlot, TileArt>
}

/** For a card that shows the canvases and takes no taps. */
internal class CanvasesOnly(private val drawn: State<Map<CanvasSlot, TileArt>>) :
    DrawnCanvases,
    TileActs by NoActs {
    override val canvases get() = drawn.value
}

internal val LocalFriendLinks = staticCompositionLocalOf<TileLinkAsk?> { null }

/** The taps of the viewer on the tiles of the friend [name]: only links, the first of a host after a question. */
internal class FriendTileActs(private val links: TileLinkAsk, private val name: String) : TileActs {
    override fun allows(tile: String) = true

    override fun act(tile: String, tap: Tap) = Unit

    override fun takes(tap: Tap) = tap.open_.isNotEmpty()

    override fun opens(spot: TileSpot, address: String, open: (String) -> Unit) = links.tapped(address, name, spot, open)
}

/** A series of taps on one tile; [first] returns the state from before all of them. */
internal data class UndoNotice(val tile: String, val first: TileUndo, val count: Int)

private val SeriesGap = 6.seconds

/** The owner's taps on their own custom tiles, run one at a time in the order they were made. */
@Stable
internal class OwnTileActs(
    private val tiles: CustomTiles,
    private val scope: CoroutineScope,
    private val logWarn: LogError,
    private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : DrawnCanvases {
    private var view by mutableStateOf(tiles.view.value)
    override var canvases by mutableStateOf(tiles.canvases.value)
        private set

    var last: UndoNotice? by mutableStateOf(null)
        private set

    var refusals by mutableIntStateOf(0)
        private set

    private val order = Mutex()
    private var series: UndoNotice? = null
    private var seriesAt: ComparableTimeMark = time.markNow()
    private var lapse: Job? = null

    suspend fun follow(): Nothing = coroutineScope {
        launch { tiles.canvases.collect { canvases = it } }
        tiles.view.collect { view = it }
    }

    override fun allows(tile: String) = view.takesActs(tile)

    override fun inSeries(tile: String) = last?.tile == tile

    override fun act(tile: String, tap: Tap) {
        val at = time.markNow()
        scope.launch {
            order.withLock {
                attempt { tiles.actOnTile(tile, tap.act, tap.knob) }
                    .onSuccess { undo -> if (undo == null) failed("tile_act_refused", tile) else tapped(tile, undo, at) }
                    .onFailure { failed("tile_act_failed", tile, it) }
            }
        }
    }

    fun undo() {
        if (last == null) return
        scope.launch {
            order.withLock {
                val undone = series ?: return@withLock
                series = null
                show(null)
                attempt { tiles.undoTile(undone.first) }
                    .onFailure { failed("tile_undo_failed", undone.tile, it) }
            }
        }
    }

    fun nameOf(tile: String) = view.tiles.firstOrNull { it.id == tile }?.name.orEmpty()

    private fun tapped(tile: String, undo: TileUndo, at: ComparableTimeMark) {
        val running = series?.takeIf { it.tile == tile && at - seriesAt < SeriesGap }
        val next = running?.copy(count = running.count + 1) ?: UndoNotice(tile, undo, 1)
        series = next
        seriesAt = at
        show(next)
    }

    private fun show(notice: UndoNotice?) {
        lapse?.cancel()
        last = notice
        if (notice == null) return
        lapse = scope.launch {
            delay(SeriesGap)
            last = null
        }
    }

    private fun failed(event: String, tile: String, cause: Throwable? = null) {
        refusals++
        logWarn(event, arrayOf("tile" to tile), cause)
    }
}
