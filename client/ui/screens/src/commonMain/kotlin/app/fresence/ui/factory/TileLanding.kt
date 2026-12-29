package app.fresence.ui.factory

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

internal const val TILE_FLIGHT_TAG = "tile_flight"

private val Born = 56.dp
private val BornRise = 44.dp
private val NO_CELL_AFTER = 2.seconds
private const val HALF = 0.5f
private const val SEED_CORNER = 0.1f

/** Lifts a tile drawn while this editor watched out of the ask field into its cell; any other is seen once its cell stands. */
@Composable
internal fun TileLanding(waits: TileWaitState, modifier: Modifier = Modifier) {
    val wait by waits.wait.collectAsStateWithLifecycle()
    val slots = waits.slots
    var watched by remember(waits) { mutableStateOf<String?>(null) }
    val now = wait
    SideEffect {
        if (now is TileWait.Drawing && now.fresh) {
            watched = now.tile
            slots.arriving = now.tile
        } else if (now !is TileWait.Made) {
            slots.arriving = null
        }
    }
    DisposableEffect(slots) { onDispose { slots.arriving = null } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.onPlaced { origin = it.positionInRoot() }) {
        if (now !is TileWait.Made) return@Box
        val land = {
            slots.arriving = null
            waits.send(TileWaitEvent.Seen)
        }
        val from = slots.figure
        if (now.tile == watched && from != null) {
            Flight(slots, now.tile, from, { origin }, land)
        } else {
            SeenOnceInItsCell(waits)
        }
    }
}

/** A finished tile stays announced until its cell has stood on a screen. */
@Composable
internal fun SeenOnceInItsCell(waits: TileWaitState) {
    val wait by waits.wait.collectAsStateWithLifecycle()
    val tile = (wait as? TileWait.Made)?.tile ?: return
    val slots = waits.slots
    LaunchedEffect(slots, tile) {
        snapshotFlow { slots.bounds[tile]?.takeUnless { it.isEmpty } }.filterNotNull().first()
        slots.arriving = null
        waits.send(TileWaitEvent.Seen)
    }
}

@Composable
private fun Flight(slots: TileSlots, tile: String, from: Rect, origin: () -> Offset, onLand: () -> Unit) {
    val born = remember(tile) { Animatable(0f) }
    val gone = remember(tile) { Animatable(0f) }
    val landed by rememberUpdatedState(onLand)
    LaunchedEffect(slots, tile) {
        val growing = launch { born.animateTo(1f, Motion.tileBirth) }
        val there = withTimeoutOrNull(NO_CELL_AFTER) {
            snapshotFlow { slots.looks[tile] != null && slots.bounds[tile]?.isEmpty == false }.first { it }
        }
        growing.join()
        if (there != null) gone.animateTo(1f, Motion.tileLanding)
        landed()
    }
    val cell = slots.bounds[tile]?.takeUnless { it.isEmpty }
    Box(Modifier.testTag(TILE_FLIGHT_TAG)) {
        FlyingTile(slots.looks[tile], from, cell ?: from, { born.value }, { gone.value }, origin)
    }
}

/**
 * Grows out of the figure of the field as a shape of its colour, then shows the cell's own picture, laid out once
 * at its size and only scaled, so it lands without a change.
 */
@Composable
private fun FlyingTile(look: (@Composable () -> Unit)?, from: Rect, cell: Rect, born: () -> Float, gone: () -> Float, origin: () -> Offset) {
    val (width, height) = with(LocalDensity.current) { cell.width.toDp() to cell.height.toDp() }
    val seen = animateFloatAsState(if (look != null) 1f else 0f, Motion.tileBirth)
    val hidden by remember(seen) { derivedStateOf { seen.value < 1f } }
    val colors = MaterialTheme.colorScheme
    val moving = Modifier.graphicsLayer {
        val side = lerp(from.width, Born.toPx(), born())
        val centre = from.center - Offset(0f, BornRise.toPx() * born())
        val at = lerp(Rect(centre - Offset(side / 2, side / 2), Size(side, side)), cell, gone())
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = at.left - origin().x
        translationY = at.top - origin().y
        scaleX = at.width / cell.width
        scaleY = at.height / cell.height
        alpha = born().coerceIn(0f, 1f)
    }
    Box(Modifier.size(width, height).then(moving)) {
        if (hidden) {
            Box(
                Modifier.matchParentSize().drawBehind {
                    val paint = lerp(colors.primary, colors.secondaryContainer, born())
                    drawRoundRect(paint, cornerRadius = CornerRadius(size.width * lerp(HALF, SEED_CORNER, born())), alpha = 1f - seen.value)
                },
            )
        }
        if (look != null) Box(Modifier.graphicsLayer { alpha = seen.value }) { look() }
    }
}
