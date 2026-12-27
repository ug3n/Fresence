package app.fresence.ui.rooms

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.TileArrival
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.kind
import app.fresence.card.tile.visibility
import app.fresence.model.PersonCardView
import app.fresence.model.WidgetView
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

private const val ARRIVE_FROM_SCALE = 0.92f
private const val READING_WAIT_NANOS = 2_000_000_000L

// The preview card and the card of the account draw the same starter tiles under different widget ids.
internal data class StarterTile(val grid: GridKind, val kind: WidgetKind, val nth: Int)

internal fun PersonCardView.starterTiles(grid: GridKind): List<StarterTile> {
    val seen = mutableMapOf<WidgetKind, Int>()
    return widgets(grid).map { view ->
        val kind = view.widget.kind
        val nth = seen.getOrElse(kind) { 0 }
        seen[kind] = nth + 1
        StarterTile(grid, kind, nth)
    }
}

private fun PersonCardView.widgets(grid: GridKind): List<WidgetView> = if (grid == GridKind.ROW) row else detail

internal class StarterCard(val tiles: List<StarterTile>, val visibility: (StarterTile) -> Visibility?)

// Two cards are mounted while the page of the first room replaces the preview; the one mounted last says which tiles there are.
@Stable
internal class StarterArrival {
    private class Part {
        val alpha = Animatable(0f)
        val scale = Animatable(ARRIVE_FROM_SCALE)
        val value = Animatable(0f)
        var pending = true
    }

    private val parts = mutableMapOf<StarterTile, Part>()
    private val cards = mutableStateListOf<StarterCard>()
    private val finished get() = parts.isNotEmpty() && parts.values.none { it.pending }

    private fun part(tile: StarterTile?): Part? = tile?.let { parts[it] ?: if (finished) null else Part().also { part -> parts[tile] = part } }

    private fun visibility(tile: StarterTile) = cards.lastOrNull()?.visibility?.invoke(tile)

    fun mount(card: StarterCard) {
        cards += card
    }

    fun unmount(card: StarterCard) {
        cards -= card
    }

    fun tiles(shown: List<StarterTile>) = TileArrival(
        alpha = { index -> part(shown.getOrNull(index))?.alpha?.value ?: 1f },
        scale = { index -> part(shown.getOrNull(index))?.scale?.value ?: 1f },
        value = { index -> part(shown.getOrNull(index))?.value?.value ?: 1f },
    )

    suspend fun play(landed: () -> Boolean, effects: FiniteAnimationSpec<Float>) = coroutineScope {
        val playing = mutableMapOf<StarterTile, Job>()
        snapshotFlow { cards.lastOrNull()?.tiles }.filterNotNull().collect { shown ->
            (playing.keys - shown.toSet()).forEach { gone ->
                playing.remove(gone)?.cancel()
                parts -= gone
            }
            shown.filter { it !in playing }.forEach { tile -> part(tile)?.let { playing[tile] = launch { it.arrive(tile, landed, effects) } } }
        }
    }

    private suspend fun Part.arrive(tile: StarterTile, landed: () -> Boolean, effects: FiniteAnimationSpec<Float>) = coroutineScope {
        snapshotFlow { landed() }.first { it }
        pending = visibility(tile) != Visibility.HIDDEN
        snapshotFlow { visibility(tile) != Visibility.HIDDEN }.first { it }
        if (tile.kind != WidgetKind.WEATHER && visibility(tile) == Visibility.DIMMED) untilShownOrWaited(tile)
        launch { scale.animateTo(1f, Motion.tileArrive) }
        launch { value.animateTo(1f, Motion.valueFill) }
        alpha.animateTo(1f, effects)
        pending = false
    }

    private suspend fun untilShownOrWaited(tile: StarterTile) = coroutineScope {
        val waited = launch {
            val from = withFrameNanos { it }
            var now = from
            while (now - from < READING_WAIT_NANOS) now = withFrameNanos { it }
        }
        val shown = launch { snapshotFlow { visibility(tile) == Visibility.SHOWN }.first { it } }
        select<Unit> {
            waited.onJoin {}
            shown.onJoin {}
        }
        waited.cancel()
        shown.cancel()
    }
}

@Composable
internal fun rememberStarterArrival(body: PersonCardView, arrival: StarterArrival?): StarterArrival? {
    if (arrival == null) return null
    val shown = remember(body) { body.starterTiles(GridKind.ROW) + body.starterTiles(GridKind.DETAIL) }
    val views = body.row + body.detail
    val visibility by rememberUpdatedState { tile: StarterTile -> views.getOrNull(shown.indexOf(tile))?.visibility() }
    DisposableEffect(arrival, shown) {
        val card = StarterCard(shown) { visibility(it) }
        arrival.mount(card)
        onDispose { arrival.unmount(card) }
    }
    return arrival
}
