package app.fresence.ui.room

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import app.fresence.ui.layer.NodePlace
import app.fresence.uikit.blockTouches
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private val GoneAboveBarEnd = 34.dp
private val ClearAboveBarEnd = 12.dp
private val WholeBelowBarEnd = 20.dp
private val FadeIn = 24.dp
private const val EASE_STOPS = 12

internal data class BelowBar(val bar: Dp, private val room: PaddingValues) : PaddingValues by room {
    override fun calculateTopPadding() = bar + room.calculateTopPadding()
}

private fun smootherstep(x: Float) = x * x * x * (x * (x * 6f - 15f) + 10f)

private val EasedStops = Array(EASE_STOPS + 1) { i ->
    val x = i / EASE_STOPS.toFloat()
    x to Color.Black.copy(alpha = smootherstep(x))
}

internal fun barFadeShare(scrolled: Float, position: Float, step: Float, dissolve: Float, full: Float): Float {
    val fromRest = abs(position - position.roundToInt()) * step * (1f - dissolve)
    return (maxOf(scrolled, fromRest) / full).coerceIn(0f, 1f)
}

private fun RoomSwipe.barFade(full: Float) = barFadeShare(scroll?.value?.toFloat() ?: 0f, position.value, height.toFloat(), dissolve.value, full)

internal val OverCards: Modifier = Modifier.zIndex(1f).semantics {
    isTraversalGroup = true
    traversalIndex = -1f
}.blockTouches()

internal fun Modifier.fadesUnderBar(swipe: RoomSwipe, bar: Dp): Modifier = if (bar == 0.dp) this else drawWithCache { fadeUnderBar(swipe, bar) }

private fun CacheDrawScope.fadeUnderBar(swipe: RoomSwipe, bar: Dp): DrawResult {
    val goneAt = (bar - GoneAboveBarEnd).toPx().coerceAtLeast(0f)
    val clearAt = (bar - ClearAboveBarEnd).toPx()
    val wholeAt = (bar + WholeBelowBarEnd).toPx()
    fun mask(end: Float) = Brush.verticalGradient(*EasedStops, startY = goneAt, endY = end)
    val fullMask = mask(wholeAt)
    val layer = Paint()
    return onDrawWithContent {
        val share = swipe.barFade(FadeIn.toPx())
        if (share == 0f) {
            drawContent()
            return@onDrawWithContent
        }
        val edge = lerp(clearAt, wholeAt, share)
        val end = ceil(edge)
        clipRect(top = end) { this@onDrawWithContent.drawContent() }
        val top = floor(goneAt)
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(0f, top, size.width, end), layer)
        drawContent()
        // One row past each end: a mask that half covers an edge row would keep half of it.
        drawRect(if (share == 1f) fullMask else mask(edge), Offset(0f, top - 1f), Size(size.width, end - top + 2f), blendMode = BlendMode.DstIn)
        canvas.restore()
    }
}

private val PaddingValues.bar get() = (this as? BelowBar)?.bar ?: 0.dp

@Composable
internal fun rememberClearBounds(padding: PaddingValues): NodePlace<Rect> {
    val covered = with(LocalDensity.current) { padding.bar.toPx() }
    return remember(covered) { NodePlace(Rect.Zero) { at -> at.boundsInRoot().let { it.copy(top = it.top + covered) } } }
}

internal fun Modifier.landsBelowBar(padding: PaddingValues): Modifier = this then LandsBelowElement(padding.bar)

private data class LandsBelowElement(val bar: Dp) : ModifierNodeElement<LandsBelowNode>() {
    override fun create() = LandsBelowNode(bar)

    override fun update(node: LandsBelowNode) {
        node.bar = bar
    }
}

private class LandsBelowNode(var bar: Dp) :
    Modifier.Node(),
    BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        val covered = with(requireDensity()) { bar.toPx() }
        bringIntoView {
            boundsProvider()?.translate(requireLayoutCoordinates().localPositionOf(childCoordinates, Offset.Zero))
                ?.let { it.copy(top = it.top - covered) }
        }
    }
}
