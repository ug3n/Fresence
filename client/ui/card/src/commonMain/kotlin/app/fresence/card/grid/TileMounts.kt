@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.grid

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import app.fresence.card.geometry.DpRect
import app.fresence.card.geometry.rect
import app.fresence.card.tile.VisibleTile
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.dimmedAlpha
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.outline
import app.fresence.card.tile.plateColors
import app.fresence.card.tile.reading
import app.fresence.card.tile.shownShape
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private val TileShareOfFrame = 12.milliseconds

@Stable
class TileMounts(private val share: Duration = TileShareOfFrame, internal val time: TimeSource = TimeSource.Monotonic) {
    private class Card(val mount: () -> Unit) {
        val mounted = CompletableDeferred<Unit>()
    }

    private val cards = mutableStateListOf<Card>()
    private val grids = mutableStateListOf<GridMount>()
    private var spent = Duration.ZERO
    private var handed = 0
    private var usual: Duration? = null

    private fun busy() = cards.isNotEmpty() || grids.any { it.page.takesTiles() }

    suspend fun run() {
        while (true) {
            snapshotFlow(::busy).first { it }
            withFrameNanos { nextFrame() }
        }
    }

    suspend fun card(mount: () -> Unit) {
        val card = Card(mount)
        cards += card
        try {
            card.mounted.await()
        } finally {
            cards -= card
        }
    }

    /** Hands out every waiting tile at once; true when there were any. */
    fun fill(): Boolean {
        val waiting = grids.toList()
        waiting.forEach(GridMount::takeAll)
        return waiting.isNotEmpty()
    }

    internal fun nextFrame() {
        learnCost()
        val card = cards.removeFirstOrNull()
        card?.run {
            mount()
            mounted.complete(Unit)
        }
        handOut(if (card != null) 1 else tilesInAFrame())
    }

    private fun learnCost() {
        if (handed > 0 && spent > Duration.ZERO) {
            val last = spent / handed
            usual = usual?.let { (it + last) / 2 } ?: last
        }
        spent = Duration.ZERO
        handed = 0
    }

    private fun tilesInAFrame(): Int = usual?.let { (share / it).toInt() }?.coerceAtLeast(1) ?: 1

    private fun handOut(tiles: Int) {
        for (grid in grids.sortedByDescending { it.page.shown() }) {
            if (handed >= tiles) return
            if (grid.page.takesTiles()) handed += grid.take(tiles - handed)
        }
    }

    internal fun spend(cost: Duration) {
        spent += cost
    }

    internal fun join(grid: GridMount) {
        if (!grid.whole) grids += grid
    }

    internal fun leave(grid: GridMount) {
        grids -= grid
    }
}

@Stable
class TileMountPage(internal val mounts: TileMounts, internal val shown: () -> Boolean, private val fillsHidden: () -> Boolean) {
    internal fun takesTiles(): Boolean = shown() || fillsHidden()
}

val LocalTileMountPage = staticCompositionLocalOf<TileMountPage?> { null }

@Stable
internal class GridMount(val page: TileMountPage) {
    private var taken by mutableStateOf<Set<String>?>(emptySet())
    private var waiting: List<String> = emptyList()
    val whole: Boolean get() = taken == null

    fun has(tile: String): Boolean = taken?.contains(tile) != false

    fun waits(tile: VisibleTile, opened: String?, revealed: WidgetKind?): Boolean = tile.id != opened && tile.widget.kind != revealed && !has(tile.id)

    fun want(tiles: List<VisibleTile>) {
        val taken = taken ?: return
        waiting = tiles.sortedWith(ReadingOrder).map { it.id }.filter { it !in taken }
        if (waiting.isEmpty()) finish()
    }

    fun take(most: Int): Int {
        val next = waiting.take(most)
        waiting = waiting.drop(next.size)
        taken = taken?.plus(next)
        if (waiting.isEmpty()) finish()
        return next.size
    }

    fun takeAll() = finish()

    private fun finish() {
        taken = null
        page.mounts.leave(this)
    }
}

internal class TileTiming(private val mounts: TileMounts) {
    private val started = mounts.time.markNow()
    private var measured = false

    fun composed() = mounts.spend(started.elapsedNow())

    val modifier: Modifier = Modifier.layout { measurable, constraints ->
        val from = mounts.time.markNow()
        val placeable = measurable.measure(constraints)
        if (!measured) mounts.spend(from.elapsedNow())
        measured = true
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

private val ReadingOrder = compareBy<VisibleTile>({ it.widget.gridPlace.row }, { it.widget.gridPlace.col })

@Composable
internal fun rememberGridMount(tiles: List<VisibleTile>): GridMount? {
    val page = LocalTileMountPage.current ?: return null
    val mount = remember(page) { GridMount(page) }
    SideEffect { mount.want(tiles) }
    DisposableEffect(mount) {
        page.mounts.join(mount)
        onDispose { page.mounts.leave(mount) }
    }
    return mount
}

internal class WaitingPlate(private val at: DpRect, private val shape: Shape, private val color: Color) {
    private var drawn: Pair<Size, Outline>? = null

    fun DrawScope.draw() {
        val size = Size(at.width.toPx(), at.height.toPx())
        val outline = drawn?.takeIf { it.first == size }?.second ?: shape.createOutline(size, layoutDirection, this).also { drawn = size to it }
        translate(at.x.toPx(), at.y.toPx()) { drawOutline(outline, color) }
    }
}

internal fun VisibleTile.waitingPlate(cell: Dp, scheme: ColorScheme): WaitingPlate {
    val fill = scheme.plateColors(widget, hasData = view.reading() != null).first
    return WaitingPlate(widget.gridPlace.rect(cell), widget.shownShape.outline(), if (dimmed) fill.copy(alpha = fill.alpha * scheme.dimmedAlpha) else fill)
}

internal fun Modifier.waitingPlates(plates: List<WaitingPlate>): Modifier =
    if (plates.isEmpty()) this else drawBehind { plates.forEach { with(it) { draw() } } }
