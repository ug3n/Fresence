package app.fresence.ui.factory

import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A drawn tile as the screens outside the ask field follow it: a sign at home, a flight into its cell. */
sealed interface TileWait {
    data object Quiet : TileWait

    /** `fresh` says the tile had nothing to show before this run and is on no card; once false it stays so for the run. */
    data class Drawing(val tile: String, val fresh: Boolean, val named: Boolean = true) : TileWait

    /** Drawn and not yet shown to the user. */
    data class Made(val tile: String, val name: String, val fresh: Boolean) : TileWait

    fun on(event: TileWaitEvent): TileWait = when (event) {
        is TileWaitEvent.Ran -> ran(event)
        TileWaitEvent.Seen -> if (this is Made) Quiet else this
    }
}

sealed interface TileWaitEvent {
    /** `card` says the run draws a whole card, which has its own wait. */
    data class Ran(val run: TileRun?, val card: Boolean, val name: String = "", val fresh: Boolean = true, val named: Boolean = true) : TileWaitEvent

    data object Seen : TileWaitEvent
}

val TileWait.tile: String?
    get() = when (this) {
        TileWait.Quiet -> null
        is TileWait.Drawing -> tile
        is TileWait.Made -> tile
    }

/** The tile a gallery should be showing: one that is new to it. */
internal val TileWait.newTile: String?
    get() = when (this) {
        TileWait.Quiet -> null
        is TileWait.Drawing -> tile.takeIf { fresh && named }
        is TileWait.Made -> tile.takeIf { fresh }
    }

/** The run draws a tile that has no older version and is on no card, where a tile of a whole card stands without versions. */
internal fun CustomTile.firstDrawnBy(run: TileRun?) = run is TileRun.Drawing && run.tile == id && setup == null && versions.all { it.putAt >= run.startedAt }

private fun TileWait.ran(event: TileWaitEvent.Ran): TileWait = when (val run = event.run.takeUnless { event.card }) {
    is TileRun.Drawing -> TileWait.Drawing(run.tile, event.fresh && (this !is TileWait.Drawing || tile != run.tile || fresh), event.named)

    is TileRun.Made -> if (run.card) {
        TileWait.Quiet
    } else if (this is TileWait.Drawing && tile == run.tile) {
        TileWait.Made(run.tile, event.name, fresh)
    } else {
        unseen
    }

    is TileRun.Failed, is TileRun.Waits, null -> if (event.card) TileWait.Quiet else unseen
}

private val TileWait.unseen: TileWait
    get() = when (this) {
        is TileWait.Made -> this
        TileWait.Quiet, is TileWait.Drawing -> TileWait.Quiet
    }

/** One for the whole app, so that an unseen tile outlives the editor. */
class TileWaitState(tiles: CustomTiles, cards: CustomCards, scope: CoroutineScope) {
    internal val slots = TileSlots()
    private val mutable = MutableStateFlow<TileWait>(TileWait.Quiet)
    val wait: StateFlow<TileWait> = mutable.asStateFlow()

    init {
        scope.launch {
            combine(tiles.tileAgentHost?.run ?: flowOf(null), tiles.view, cards.cards) { run, view, drawn ->
                val tile = view.tiles.firstOrNull { it.id == run?.tile }
                TileWaitEvent.Ran(run, drawn.any { it.id == run?.tile }, tile?.name.orEmpty(), tile?.firstDrawnBy(run) != false, tile != null)
            }.collect(::send)
        }
    }

    fun send(event: TileWaitEvent) = mutable.update { it.on(event) }
}
