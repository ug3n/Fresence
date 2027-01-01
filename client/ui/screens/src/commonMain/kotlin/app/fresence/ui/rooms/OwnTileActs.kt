package app.fresence.ui.rooms

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import app.fresence.card.scene.TileActs
import app.fresence.card.scene.TileSpot
import app.fresence.media.LogError
import app.fresence.model.PlaceSearch
import app.fresence.model.scene.CanvasSlot
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.KnobValue
import app.fresence.model.scene.TileActed
import app.fresence.model.scene.TileUndo
import app.fresence.model.scene.knob
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.TileAnswered
import app.fresence.ui.model.TileAskRequest
import app.fresence.ui.rooms.ask.AskPickers
import app.fresence.ui.rooms.ask.AskedTile
import app.fresence.ui.rooms.ask.TileAsking
import app.fresence.ui.rooms.link.TileLinkAsk
import app.fresence.uikit.attempt
import fresence.content.v1.FieldValue
import fresence.content.v1.Tap
import fresence.content.v1.TileArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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

/** A series of taps on one tile; [undo] takes back all of them. */
internal data class UndoNotice(val tile: String, val undo: TileUndo, val count: Int)

private val SeriesGap = UndoShown
private val TileUpWait = 6.seconds
private val NoCell = TileSpot(Rect.Zero, Color.Transparent)

/** The owner's taps on their own custom tiles, run one at a time in the order they were made. */
@Stable
internal class OwnTileActs(
    private val tiles: CustomTiles,
    private val scope: CoroutineScope,
    private val logWarn: LogError,
    private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    places: PlaceSearch? = null,
    pickers: AskPickers? = null,
) : DrawnCanvases {
    private var view by mutableStateOf(tiles.view.value)
    override var canvases by mutableStateOf(tiles.canvases.value)
        private set

    var last: UndoNotice? by mutableStateOf(null)
        private set

    var refusals by mutableIntStateOf(0)
        private set

    /** Why the journal took no record of the last tap. */
    var refused: JournalRefusal? by mutableStateOf(null)
        private set

    val coversQuickButton get() = last != null || refused != null

    val asking = TileAsking(undoable(tiles), places, pickers, scope) { tile, cause -> failed("tile_ask_refused", tile, cause) }

    private val order = Mutex()
    private var series: UndoNotice? = null
    private var seriesAt: ComparableTimeMark = time.markNow()
    private val window = UndoWindow(scope)
    private val saying = UndoWindow(scope)

    suspend fun follow(): Nothing = coroutineScope {
        launch { tiles.canvases.collect { canvases = it } }
        tiles.view.collect { view = it }
    }

    override fun allows(tile: String) = view.takesActs(tile)

    override fun inSeries(tile: String) = last?.tile == tile

    override fun act(tile: String, tap: Tap) = run(tile, tap, spot = null)

    override fun act(tile: String, tap: Tap, spot: TileSpot) = run(tile, tap, spot)

    private fun run(tile: String, tap: Tap, spot: TileSpot?) {
        val at = time.markNow()
        scope.launch {
            order.withLock {
                attempt {
                    val ask = spot?.let { tiles.tileAsk(tile, tap.act) }
                    if (ask == null) {
                        when (val acted = tiles.actOnTile(tile, tap.act, tap.knob)) {
                            is TileActed.Taken -> tapped(tile, acted.undo, at)

                            is TileActed.Refused -> {
                                failed("tile_act_refused", tile)
                                say(acted.why)
                            }

                            null -> failed("tile_act_refused", tile)
                        }
                    } else {
                        asking.ask(AskedTile(tile, tap.act, tap.knob, ask, spot))
                    }
                }.onFailure { failed("tile_act_failed", tile, it) }
            }
        }
    }

    /** A tap made outside the app: the tile may not be up yet, and there is no cell to grow from. */
    fun askFromOutside(request: TileAskRequest) {
        scope.launch {
            attempt {
                val up = withTimeoutOrNull(TileUpWait) { tiles.view.first { it.takesActs(request.tile) } }
                val ask = up?.let { tiles.tileAsk(request.tile, request.act) }
                if (ask == null) {
                    failed("tile_ask_refused", request.tile)
                } else {
                    // The newer tap takes the place of a question left open.
                    if (asking.question?.let { it.tile == request.tile && it.act == request.act } == false) asking.cancel()
                    asking.ask(AskedTile(request.tile, request.act, request.knob, ask, NoCell))
                }
            }.onFailure { failed("tile_act_failed", request.tile, it) }
        }
    }

    fun undo() {
        if (last == null) return
        scope.launch {
            order.withLock {
                val undone = series ?: return@withLock
                series = null
                show(null)
                attempt { tiles.undoTile(undone.undo) }
                    .onFailure { failed("tile_undo_failed", undone.tile, it) }
            }
        }
    }

    fun nameOf(tile: String) = view.tiles.firstOrNull { it.id == tile }?.name.orEmpty()

    private fun undoable(tiles: CustomTiles): CustomTiles = object : CustomTiles by tiles {
        override suspend fun answerTileAsk(tile: String, act: String, typed: FieldValue, value: KnobValue?, added: (TileUndo) -> Unit): TileAnswered {
            val at = time.markNow()
            return tiles.answerTileAsk(tile, act, typed, value) {
                tapped(tile, it, at)
                added(it)
            }
        }
    }

    private fun tapped(tile: String, undo: TileUndo, at: ComparableTimeMark) {
        val held = refused != null && last?.tile == tile
        val running = series?.takeIf { it.tile == tile && (held || at - seriesAt < SeriesGap) }
        val next = running?.copy(undo = running.undo.then(undo), count = running.count + 1) ?: UndoNotice(tile, undo, 1)
        series = next
        seriesAt = at
        say(null)
        show(next)
    }

    private fun say(why: JournalRefusal?) {
        refused = why
        if (why == null) return saying.stop()
        window.stop()
        saying.restart {
            refused = null
            last?.let {
                seriesAt = time.markNow()
                show(it)
            }
        }
    }

    private fun show(notice: UndoNotice?) {
        last = notice
        if (notice == null) window.stop() else window.restart { last = null }
    }

    private fun failed(event: String, tile: String, cause: Throwable? = null) {
        refusals++
        logWarn(event, arrayOf("tile" to tile), cause)
    }
}
