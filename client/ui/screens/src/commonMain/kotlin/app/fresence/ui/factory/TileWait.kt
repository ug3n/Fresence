package app.fresence.ui.factory

import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSketch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

enum class DrawStage { READING, DRAWING, LOOKING }

/** The wait for one drawn tile as the screens show it: a canvas in the editor, its slot once folded, a sign at home. */
sealed interface TileWait {
    data object Quiet : TileWait

    data class Drawing(
        val tile: String,
        val agent: String,
        val startedAt: Instant,
        val stage: DrawStage,
        val folded: Boolean = false,
        val sketch: TileSketch? = null,
    ) : TileWait

    /** Drawn and not yet shown to the user. */
    data class Made(val tile: String, val name: String, val folded: Boolean) : TileWait

    fun on(event: TileWaitEvent): TileWait = when (event) {
        is TileWaitEvent.Ran -> ran(event)
        TileWaitEvent.Fold -> if (this is Drawing) copy(folded = true) else this
        TileWaitEvent.Unfold -> if (this is Drawing) copy(folded = false) else this
        TileWaitEvent.Seen -> if (this is Made) Quiet else this
    }
}

sealed interface TileWaitEvent {
    /** `card` says the run draws a whole card, which has its own wait. */
    data class Ran(val run: TileRun?, val card: Boolean, val name: String = "") : TileWaitEvent

    data object Fold : TileWaitEvent

    data object Unfold : TileWaitEvent

    data object Seen : TileWaitEvent
}

val TileWait.tile: String?
    get() = when (this) {
        TileWait.Quiet -> null
        is TileWait.Drawing -> tile
        is TileWait.Made -> tile
    }

/** The wait takes the middle of an editor: not folded and not over. */
val TileWait.onCanvas: Boolean
    get() = this is TileWait.Drawing && !folded || this is TileWait.Made && !folded

private val TileRun.Drawing.stage
    get() = when {
        looking -> DrawStage.LOOKING
        calledAt != null -> DrawStage.DRAWING
        else -> DrawStage.READING
    }

private fun TileWait.ran(event: TileWaitEvent.Ran): TileWait = when (val run = event.run.takeUnless { event.card }) {
    is TileRun.Drawing ->
        TileWait.Drawing(run.tile, run.agent, run.startedAt, run.stage, this is TileWait.Drawing && tile == run.tile && folded, run.sketch)

    is TileRun.Made -> if (run.card) {
        TileWait.Quiet
    } else if (this is TileWait.Drawing && tile == run.tile) {
        TileWait.Made(run.tile, event.name, folded)
    } else {
        unseen
    }

    is TileRun.Failed, null -> if (event.card) TileWait.Quiet else unseen
}

private val TileWait.unseen: TileWait
    get() = when (this) {
        is TileWait.Made -> this
        TileWait.Quiet, is TileWait.Drawing -> TileWait.Quiet
    }

/** One for the whole app, so that a fold and an unseen tile outlive the editor. */
class TileWaitState(tiles: CustomTiles, cards: CustomCards, scope: CoroutineScope) {
    internal val slots = TileSlots { send(TileWaitEvent.Unfold) }
    private val mutable = MutableStateFlow<TileWait>(TileWait.Quiet)
    val wait: StateFlow<TileWait> = mutable.asStateFlow()

    init {
        scope.launch {
            combine(tiles.tileAgentHost?.run ?: flowOf(null), tiles.view, cards.cards) { run, view, drawn ->
                TileWaitEvent.Ran(run, drawn.any { it.id == run?.tile }, view.tiles.firstOrNull { it.id == run?.tile }?.name.orEmpty())
            }.collect(::send)
        }
    }

    fun send(event: TileWaitEvent) = mutable.update { it.on(event) }
}
