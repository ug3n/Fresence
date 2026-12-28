package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.media.ViewerPhase
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed interface TilePhase {
    data object Closed : TilePhase

    data class Viewing(val tile: String, val item: String) : TilePhase
}

// Tap, Back, Close and Lingered leave the phase as it is: the holder turns them into asks of the viewer, and the grid closes on its ViewerClosed.
sealed interface TileEvent {
    data class Tap(val tile: String, val item: String) : TileEvent

    data class Reveal(val tile: String, val item: String) : TileEvent

    data class ItemShown(val item: String) : TileEvent

    data object Back : TileEvent

    data object Close : TileEvent

    data object Lingered : TileEvent

    data object TileGone : TileEvent

    data object ViewerClosed : TileEvent
}

fun TilePhase.on(event: TileEvent): TilePhase = when (this) {
    TilePhase.Closed -> when (event) {
        is TileEvent.Tap -> TilePhase.Viewing(event.tile, event.item)
        is TileEvent.Reveal -> TilePhase.Viewing(event.tile, event.item)
        else -> this
    }
    is TilePhase.Viewing -> when (event) {
        is TileEvent.ItemShown -> copy(item = event.item)
        is TileEvent.Reveal -> if (event.tile == tile) copy(item = event.item) else this
        TileEvent.TileGone, TileEvent.ViewerClosed -> TilePhase.Closed
        else -> this
    }
}

class TileOpenState internal constructor(private val scope: CoroutineScope, initial: TilePhase = TilePhase.Closed, restoresFullScreen: Boolean = false) {
    private var stage by mutableStateOf<Stage>(
        if (initial is TilePhase.Viewing) {
            Stage.Viewing(initial, Opening(restoresFullScreen = restoresFullScreen), closedOn = emptyMap())
        } else {
            Stage.Rest(closedOn = emptyMap())
        },
    )
    internal var place by mutableStateOf<CardMediaPlace?>(null)
    internal val landed = Animatable(if (initial is TilePhase.Viewing) 0f else 1f)
    private var landing: Job? = null

    val phase: TilePhase get() = (stage as? Stage.Viewing)?.viewed ?: TilePhase.Closed
    internal val farewell: TilePhase.Viewing? get() = (stage as? Stage.Farewell)?.viewed
    internal val staged: TilePhase.Viewing? get() = (stage as? Stage.Staged)?.viewed
    private val opening: Opening? get() = (stage as? Stage.Staged)?.opening
    internal val viewerKey: Any? get() = opening

    internal fun initial(page: Int): ViewerPhase {
        val restored = opening?.takeIf { it.restoresFullScreen } ?: return ViewerPhase.Closed
        restored.restoresFullScreen = false
        return ViewerPhase.Open(page)
    }

    internal fun itemOn(tile: String): String? = staged?.takeIf { it.tile == tile }?.item ?: stage.closedOn[tile]

    internal fun attach(viewer: MediaViewerState?, series: TileSeries?) {
        val site = viewer?.siteOf(series?.friend)
        if (viewer?.path == null || series != null) site?.owner = series?.owner
        if (series != null && stage is Stage.Viewing) site?.viewed?.hostedInGrid(series.offered)
        val current = stage as? Stage.Staged ?: return
        current.opening.viewer = viewer
        current.opening.series = series
    }

    fun close() = on(TileEvent.Close)

    internal fun on(event: TileEvent, series: TileSeries? = null) {
        val before = stage
        val old = phase
        val next = old.on(event)
        when {
            before is Stage.Viewing -> if (next is TilePhase.Viewing) stage = before.copy(viewed = next) else close(before)
            next is TilePhase.Viewing -> open(Stage.Viewing(next, Opening(series), before.closedOn))
        }
        ask(event, old)
    }

    private fun open(viewing: Stage.Viewing) {
        stage = viewing
        land { landed.snapTo(0f) }
        val series = viewing.opening.series
        series?.takeIf { it.friend?.viewer == null }?.items?.firstOrNull { it.id == viewing.viewed.item }?.let { series.onOpened(it) }
    }

    private fun close(viewing: Stage.Viewing) {
        val (viewed, opening) = viewing
        stage = Stage.Farewell(viewed, opening, viewing.closedOn + (viewed.tile to viewed.item))
        opening.viewer?.takeIf { it.path == null || it.phase == ViewerPhase.Closed }?.playbacks?.values?.forEach { it.closing() }
        val fades = opening.series?.shown(viewed.item)?.id?.let { it != viewed.item } == true
        land { if (fades) landed.animateTo(1f, Motion.handoffFade) else landed.snapTo(1f) }
    }

    private fun land(move: suspend () -> Unit) {
        landing?.cancel()
        landing = scope.launch { move() }
    }

    private fun ask(event: TileEvent, old: TilePhase) {
        val viewer = opening?.viewer ?: return
        val viewedTile = (old as? TilePhase.Viewing)?.tile
        when (event) {
            is TileEvent.Tap -> if (event.tile == viewedTile) viewer.showFullScreen(true)
            is TileEvent.Reveal -> if (event.tile == viewedTile && opening?.series?.friend?.viewer !== viewer) viewer.goTo(viewer.pageOf(event.item))
            TileEvent.Back, TileEvent.Close, TileEvent.Lingered -> viewer.showFullScreen(false)
            else -> Unit
        }
    }

    internal suspend fun watch(viewer: MediaViewerState) {
        val site = viewer.siteOf(opening?.series?.friend)
        if (viewer.phase == ViewerPhase.Closed) viewer.showFullScreen(true)
        snapshotFlow { viewer.phase == ViewerPhase.Closed || viewer.hasLeft(site) }.first { it }
        on(TileEvent.ViewerClosed)
    }

    internal fun finishFarewell() {
        val farewell = stage as? Stage.Farewell ?: return
        stage = Stage.Rest(farewell.closedOn)
    }

    // Not a data class: the grid keys its viewer on the instance.
    private class Opening(var series: TileSeries? = null, var restoresFullScreen: Boolean = false, var viewer: MediaViewerState? = null)

    private sealed interface Stage {
        val closedOn: Map<String, String>

        sealed interface Staged : Stage {
            val viewed: TilePhase.Viewing
            val opening: Opening
        }

        data class Rest(override val closedOn: Map<String, String>) : Stage

        data class Viewing(override val viewed: TilePhase.Viewing, override val opening: Opening, override val closedOn: Map<String, String>) : Staged

        data class Farewell(override val viewed: TilePhase.Viewing, override val opening: Opening, override val closedOn: Map<String, String>) : Staged
    }

    internal companion object {
        fun saver(scope: CoroutineScope) = listSaver<TileOpenState, Any>(
            save = { state ->
                when (val stage = state.stage) {
                    is Stage.Viewing -> {
                        val fullScreen = stage.opening.viewer?.showing ?: stage.opening.restoresFullScreen
                        listOf(stage.viewed.tile, stage.viewed.item, fullScreen)
                    }
                    else -> emptyList()
                }
            },
            restore = { saved ->
                val tile = saved.getOrNull(0) as? String
                val item = saved.getOrNull(1) as? String
                if (tile == null || item == null || saved.getOrNull(2) != true) {
                    TileOpenState(scope)
                } else {
                    TileOpenState(scope, TilePhase.Viewing(tile, item), restoresFullScreen = true)
                }
            },
        )
    }
}
