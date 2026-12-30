package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.card.geometry.TileGap
import app.fresence.card.tile.TileOpening
import app.fresence.media.FlightClip
import app.fresence.media.FlightCut
import app.fresence.media.MediaZoomPose
import app.fresence.uikit.theme.coverScale
import app.fresence.uikit.theme.scaledAroundCentre

// The page, its still under it and its tile's chrome draw in the flight rect and at the tile, outside the laid box, so the group
// that fades them as one, like the card fades the tile, is a layer over the whole window rather than a graphicsLayer bounded by the box.
@Composable
internal fun Modifier.fadesWithItsTile(screen: MediaScreen, viewer: MediaViewerState, laid: () -> LayoutCoordinates?): Modifier {
    val group = rememberGraphicsLayer()
    val space = remember { LaidAt() }
    return onPlaced { space.at = it }.drawWithContent {
        val at = space.at?.takeIf { it.isAttached } ?: return@drawWithContent drawContent()
        drawFaded(screen, at.positionInRoot(), viewer.shownAlpha(screen, laid()), group) { this@drawWithContent.drawContent() }
    }
}

private fun DrawScope.drawFaded(screen: MediaScreen, at: Offset, alpha: Float, group: GraphicsLayer, drawn: DrawScope.() -> Unit) {
    if (alpha >= 1f) return drawn()
    val window = Rect(Offset.Zero, screen.window).translate(-at).roundToIntRect()
    group.alpha = alpha
    val owner = this
    val plain = Density(density, fontScale)
    group.record(plain, layoutDirection, window.size) {
        owner.draw(plain, layoutDirection, drawContext.canvas, size, drawContext.graphicsLayer) {
            translate(-window.left.toFloat(), -window.top.toFloat()) { drawn() }
        }
    }
    translate(window.left.toFloat(), window.top.toFloat()) { drawLayer(group) }
}

// A flight draws past the box, which would cut a graphicsLayer; the bounds of saveLayer are a size hint, so they take the window.
@Composable
internal fun Modifier.drawnInStack(screen: MediaScreen, viewer: MediaViewerState, itemId: String): Modifier {
    val space = remember { LaidAt() }
    return onPlaced { space.at = it }.drawWithContent {
        val at = space.at?.takeIf { it.isAttached } ?: return@drawWithContent
        val seen = viewer.stack.drawn.alphaOf(itemId)
        if (seen <= 0f) return@drawWithContent
        val away = (viewer.stack.stands[itemId] ?: 0f) * (size.width + TileGap.toPx())
        translate(left = away) {
            when {
                away != 0f -> clipRect { this@drawWithContent.drawContent() }
                !viewer.flying || seen >= 1f -> this@drawWithContent.drawContent()
                else -> drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(Offset.Zero, screen.window).translate(-at.positionInRoot()), Paint().apply { alpha = seen })
                    this@drawWithContent.drawContent()
                    canvas.restore()
                }
            }
        }
    }
}

private class LaidAt {
    var at by mutableStateOf<LayoutCoordinates?>(null)
}

internal class PageStills {
    private val laid = HashMap<String, LayoutCoordinates>()

    fun place(itemId: String, at: LayoutCoordinates) {
        laid[itemId] = at
    }

    fun of(itemId: String): LayoutCoordinates? = laid[itemId]?.takeIf { it.isAttached }
}

internal fun Modifier.pageStill(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    itemId: String,
    clip: FlightClip?,
    pull: () -> Offset,
): Modifier = onPlaced { stills.place(itemId, it) }
    .graphicsLayer {
        // A zoomed or shrunk media no longer covers its own still.
        val uncovered = viewer.zoom.zoomed && itemId == viewer.media?.itemId
        alpha = when {
            viewer.flying -> 1f
            uncovered -> 0f
            else -> 1f - dismissFraction(viewer.flight.pulledAway)
        }
        val left = viewer.leftPose(itemId) ?: MediaZoomPose()
        val scale = if (viewer.flying) 1f else viewer.pulledScale * left.scale
        scaleX = scale
        scaleY = scale
        translationX = left.offset.x
        translationY = left.offset.y
        compositingStrategy = FadesEachDraw
    }
    .drawWithContent {
        val at = stills.of(itemId)
        if (!viewer.flying || at == null) return@drawWithContent drawContent()
        val row = viewer.flightRow(screen, stills, clip, pull()) ?: return@drawWithContent
        if (itemId == row.shownId && screen.shown === viewer) screen.drawnFlight = row.frame
        val offset = viewer.rowOffset(itemId) ?: return@drawWithContent
        val drawn = viewer.placeInRow(screen, row, itemId, at.box().translate(-offset, 0f), pull()) ?: return@drawWithContent
        drawInFlightRow(row, drawn, at.positionInRoot()) { this@drawWithContent.drawContent() }
    }

// The shown page flies in its flight rect; every other page keeps its place in the pager row beside it, a pitch that shrinks
// with the flight per page, and shows only inside the shown page's rect.
private class FlightRow(val shownId: String, val frame: Rect, val shift: Float)

private fun MediaViewerState.flightRow(screen: MediaScreen, stills: PageStills, clip: FlightClip?, pull: Offset): FlightRow? {
    val shownId = shown?.id ?: return null
    val laid = stills.of(shownId) ?: return null
    val offset = rowOffset(shownId) ?: return null
    val rest = laid.box().translate(-offset, 0f)
    val flown = flownRect(screen, rest, pull)
    val shift = (pager.restPitch - rest.width + (clip?.visibleIn(flown) ?: flown).width) / pager.restPitch
    return FlightRow(shownId, flown.translate(offset * shift, 0f), shift)
}

private fun MediaViewerState.placeInRow(screen: MediaScreen, row: FlightRow, itemId: String, rest: Rect, pull: Offset): Rect? {
    val offset = rowOffset(itemId) ?: return null
    return flownRect(screen, rest, pull).translate(offset * row.shift, 0f)
}

// The card viewer keeps its pages over each other in a flight too, as its crossfade draws them.
private fun MediaViewerState.rowOffset(itemId: String): Float? = if (place != null) 0f else pager.rowOffset(pageOf(itemId))

// The still and the media of the shown page share the flight rect, so the rounded outline is clipped once over both and
// antialiases once; each of them draws unclipped inside it.
@Composable
internal fun BoxScope.FlightOutline(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    clip: FlightClip?,
    pull: () -> Offset,
    content: @Composable BoxScope.() -> Unit,
) {
    val space = remember { LaidAt() }
    Box(
        Modifier.matchParentSize()
            .onPlaced { space.at = it }
            .drawWithContent {
                val at = space.at?.takeIf { it.isAttached }
                val row = if (clip != null && viewer.flying && at != null) viewer.flightRow(screen, stills, clip, pull()) else null
                if (row == null) {
                    drawContent()
                } else {
                    val local = row.frame.translate(-at!!.positionInRoot())
                    val outline = clip!!.outlineIn(local.size, layoutDirection, this).onEach { it.translate(local.topLeft) }
                    drawWithin(outline, local) { this@drawWithContent.drawContent() }
                }
                if (at != null) drawLifted(viewer, at)
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

// The clip is applied once, when the layer is composited: without the layer every draw under it would antialias the same edge
// again. The bounds of saveLayer are a size hint, not a clip.
private fun DrawScope.drawWithin(outline: List<Path>, bounds: Rect, draw: DrawScope.() -> Unit) = withTransform({ outline.forEach { clipPath(it) } }) {
    drawIntoCanvas { canvas ->
        canvas.saveLayer(bounds, Paint())
        draw()
        canvas.restore()
    }
}

private fun DrawScope.drawInFlightRow(row: FlightRow, drawn: Rect, at: Offset, draw: DrawScope.() -> Unit) {
    val local = row.frame.translate(-at)
    clipRect(local.left, local.top, local.right, local.bottom) { drawFlown(drawn.translate(-at), Rect(Offset.Zero, size), draw) }
}

private fun LayoutCoordinates.box() = Rect(positionInRoot(), size.toSize())

private fun MediaViewerState.flownRect(screen: MediaScreen, box: Rect, pull: Offset): Rect {
    val window = Rect(Offset.Zero, screen.window)
    return flight.place(tile.originIn(window), box.translate(-pull).scaledAroundCentre(pulledScale), window)
}

private fun MediaViewerState.shownAlpha(screen: MediaScreen, placed: LayoutCoordinates?): Float {
    val p = flight.p.coerceIn(0f, 1f)
    val window = Rect(Offset.Zero, screen.window)
    val end = placed?.takeIf { it.isAttached }?.let { flight.end(tile.originIn(window), it.box(), window) }
    return if (end != null && end.seen < 1f) vanishWindow(p) else lerp(tile.alpha(), 1f, p)
}

// Measured from a laid page, so a page the pager composes beyond the viewport or heads to before it is laid has its offset too.
private fun PagerState.rowOffset(page: Int): Float? {
    val laid = layoutInfo.visiblePagesInfo.firstOrNull()?.takeIf { page >= 0 } ?: return null
    return laid.offset + (page - laid.index) * restPitch
}

internal val PagerState.restPitch get() = (layoutInfo.pageSize + layoutInfo.pageSpacing).toFloat()

// Draws the laid media in the flight's rect: a cover crop of the origin at p 0, the laid fit at p 1, clipped to the morphing outline.
internal fun Modifier.flown(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    itemId: String,
    clip: FlightClip?,
    pull: () -> Offset,
    laid: () -> LayoutCoordinates?,
): Modifier = drawWithContent {
    if (!viewer.flying) {
        if (screen.shown === viewer) screen.drawnFlight = null
        return@drawWithContent drawContent()
    }
    val placed = laid()?.takeIf { it.isAttached } ?: return@drawWithContent drawContent()
    val row = viewer.flightRow(screen, stills, clip, pull()) ?: return@drawWithContent
    val drawn = viewer.placeInRow(screen, row, itemId, placed.box(), pull()) ?: return@drawWithContent
    drawInFlightRow(row, drawn, placed.positionInRoot()) { this@drawWithContent.drawContent() }
}

private fun DrawScope.drawFlown(local: Rect, content: Rect, draw: DrawScope.() -> Unit) {
    val scale = coverScale(content.size, local.size)
    translate(local.left, local.top) {
        val fitted = {
            withTransform({
                translate((local.width - content.width * scale) / 2, (local.height - content.height * scale) / 2)
                scale(scale, scale, Offset.Zero)
                translate(-content.left, -content.top)
            }) { draw() }
        }
        clipRect(0f, 0f, local.width, local.height) { fitted() }
    }
}

@Composable
internal fun rememberFlightClip(opening: TileOpening): FlightClip? {
    val viewer = opening.viewer ?: return null
    val cut = when {
        viewer.place != null -> FlightCut.Corners
        opening.landsWithDots -> FlightCut.OriginShape
        else -> FlightCut.OriginAspect
    }
    return remember(cut, viewer, viewer.tile) {
        FlightClip(viewer.tile.slot, viewer.screenSlot, { viewer.screenFrame }, { viewer.tile.frame }, cut) { viewer.tile.inset }
    }
}

internal fun dismissFraction(pulled: Float) = (pulled / DISMISS_FULL).coerceIn(0f, 1f)

// The shades of the chrome reach past the media, so they are gone before the card shows through the backdrop.
internal val MediaViewerState.shades: Float get() = shadeWindow((1f - dismissFraction(flight.pulledAway)) * flight.p)

internal val MediaViewerState.pulledScale: Float get() = 1f - PULL_SHRINKS * dismissFraction(flight.pull.value.getDistance())
