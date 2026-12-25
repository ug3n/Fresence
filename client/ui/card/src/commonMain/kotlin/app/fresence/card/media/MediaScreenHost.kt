
package app.fresence.card.media

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.backdrop
import app.fresence.card.tile.placed
import app.fresence.card.tile.polygon
import app.fresence.media.FlightClip
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.media.MediaPlayers
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.uikit.BackHandler
import app.fresence.uikit.theme.coverScale
import fresence.content.v1.TileShape
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun rememberMediaScreen(): MediaScreen {
    val flights = rememberCoroutineScope()
    return remember { MediaScreen(flights) }
}

@Composable
internal fun MediaScreenHost(screen: MediaScreen) {
    for (viewer in screen.overlays) {
        key(viewer) {
            MaterialTheme(colorScheme = app.fresence.uikit.theme.LocalDarkColorScheme.current) {
                val lightbox = windowHoldsLightbox()
                CompositionLocalProvider(
                    LocalViewerSide provides if (lightbox) LightboxMediaSide else 0.dp,
                    LocalViewerCorner provides if (lightbox) RoundedTileRadius else 0.dp,
                ) { MediaScreenHost(screen, viewer) }
            }
        }
    }
}

@Composable
private fun MediaScreenHost(screen: MediaScreen, viewer: MediaViewerState) {
    if (screen.overlaid(viewer)) ViewerOverlay(screen, viewer)
}

// The current page flies between its origin and the screen on the viewer's one flight; neighbours and the backdrop fade with it.
@Composable
private fun ViewerOverlay(screen: MediaScreen, viewer: MediaViewerState) {
    val opening = viewer.opening ?: return
    val playback = opening.series ?: return
    val flight = viewer.flight
    val showing = viewer.showing
    val dismiss = flight.pull
    var frame by remember { mutableStateOf<Rect?>(null) }
    var laid by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    val clip = rememberFlightClip(opening)
    val stills = remember { PageStills() }
    val pull = { dismiss.value.roundToInt().toFloat() }
    BackHandler(showing) { playback.fullscreen = false }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .touchesPassUnless { viewer.showing }
            .then(if (showing) Modifier.pointerInput(Unit) { swallowTouches() } else Modifier),
    ) {
        val box = lightboxSize(DpSize(maxWidth, maxHeight))
        val stage = box?.let { size ->
            val px = with(density) { IntSize(size.width.roundToPx(), size.height.roundToPx()) }
            IntRect(Alignment.Center.align(px, IntSize(constraints.maxWidth, constraints.maxHeight), LayoutDirection.Ltr), px)
        }
        val decodeSize = stage?.size ?: IntSize(constraints.maxWidth, constraints.maxHeight)
        ViewerBackdrop(viewer, stage) { playback.fullscreen = false }
        Box(if (box == null) Modifier.fillMaxSize() else Modifier.align(Alignment.Center).size(box)) {
            Box(
                Modifier.fillMaxSize().offset { IntOffset(0, dismiss.value.roundToInt()) }.fadesWithItsTile(screen, viewer) { laid },
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalViewerDecodeSize provides decodeSize) {
                    ViewerMediaSpace(
                        spills = { stage == null && viewer.zoom.zoomed },
                        flying = { viewer.flying },
                        spillBelow = { opening.spillBelow },
                    ) {
                        FlightOutline(screen, viewer, stills, clip, pull) {
                            SeriesPager(
                                opening,
                                viewer.pager,
                                cropped = false,
                                shownId = { null },
                                shape = SlotShape.rounded(LocalViewerCorner.current),
                                eachStill = { item -> Modifier.pageStill(screen, viewer, stills, item.id, clip, pull) },
                            )
                            val placement = Modifier.onPlaced { placed ->
                                laid = placed
                                frame = placed.boundsInRoot().translate(-(stage?.topLeft?.toOffset() ?: Offset.Zero)).translate(0f, -dismiss.value)
                            }
                            ViewerShownMedia(screen, viewer, stage, stills, clip, pull, placement) { laid }
                        }
                    }
                }
            }
            ViewerStageLayer(viewer, opening, frame)
        }
    }
}

@Composable
private fun ViewerStageLayer(viewer: MediaViewerState, opening: TileOpening, frame: Rect?) {
    val flight = viewer.flight
    val dismiss = flight.pull
    val density = LocalDensity.current
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = 1f - dismissFraction(flight.pulledAway)
            compositingStrategy = if (ModulatedAlphaReachesNestedLayers) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto
        },
    ) {
        CompositionLocalProvider(LocalStageReach provides viewer.showing) {
            MediaStage(opening, fullscreen = true, dismiss, frame)
            ViewerChrome(
                opening,
                viewer.owner,
                Modifier.graphicsLayer { alpha = chromeWindow(flight.p) },
                mediaWidth = frame?.let { with(density) { it.width.toDp() } } ?: Dp.Infinity,
            )
        }
    }
}

@Composable
private fun ViewerBackdrop(viewer: MediaViewerState, stage: IntRect?, close: () -> Unit) {
    val flight = viewer.flight
    val kept = { 1f - dismissFraction(flight.pulledAway) }
    Box(
        Modifier.fillMaxSize()
            .then(if (viewer.showing && stage != null) Modifier.pointerInput(stage) { closeOnTapOutside(stage) { close() } } else Modifier)
            .drawBehind {
                val backdrop = kept() * flight.p.coerceIn(0f, 1f)
                if (stage == null) {
                    drawRect(ViewerBackdropColor, alpha = backdrop)
                } else {
                    drawRect(ViewerBackdropColor, alpha = LIGHTBOX_SCRIM_ALPHA * backdrop)
                    drawRoundRect(
                        ViewerBackdropColor,
                        stage.topLeft.toOffset(),
                        stage.size.toSize(),
                        CornerRadius(LightboxCorner.toPx()),
                        alpha = boxWindow(flight.p) * kept(),
                    )
                }
            },
    )
}

@Composable
private fun ViewerShownMedia(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stage: IntRect?,
    stills: PageStills,
    clip: FlightClip?,
    pull: () -> Float,
    modifier: Modifier = Modifier,
    laid: () -> LayoutCoordinates?,
) {
    val opening = viewer.opening ?: return
    val media = viewer.media ?: return
    val density = LocalDensity.current
    val below = opening.spillBelow
    Box(
        (media.aspect?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
            .then(modifier)
            .onPlaced { coordinates ->
                viewer.zoomCoordinates = coordinates
                viewer.screenFrame = coordinates.size.toSize()
                viewer.zoom.fit(
                    coordinates.size.toSize(),
                    if (stage == null) coordinates.zoomRoom(density, below) else Rect(Offset.Zero, coordinates.size.toSize()),
                )
            }
            .onPage(viewer.pager, opening.items, media.itemId) { viewer.flying && laid()?.isAttached == true }
            .flown(screen, viewer, stills, media.itemId, clip, pull, laid)
            .mediaZoom(viewer)
            .mediaSlot(viewer.screenSlot, SlotShape.rounded(LocalViewerCorner.current), { it.atZoom(viewer.zoom.pose.scale) }) { !viewer.flownOnScreen }
            .testTag(MEDIA_ZOOM_TAG),
    ) {
        key(media.itemId) { media.view(true) }
    }
}

// The page, its still under it and its tile's chrome draw in the flight rect and at the tile, outside the laid box, so the group
// that fades them as one, like the card fades the tile, is a layer over the whole window rather than a graphicsLayer bounded by the box.
@Composable
private fun Modifier.fadesWithItsTile(screen: MediaScreen, viewer: MediaViewerState, laid: () -> LayoutCoordinates?): Modifier {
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

private class LaidAt {
    var at by mutableStateOf<LayoutCoordinates?>(null)
}

private class PageStills {
    private val laid = HashMap<String, LayoutCoordinates>()

    fun place(itemId: String, at: LayoutCoordinates) {
        laid[itemId] = at
    }

    fun of(itemId: String): LayoutCoordinates? = laid[itemId]?.takeIf { it.isAttached }
}

private fun Modifier.pageStill(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    itemId: String,
    clip: FlightClip?,
    pull: () -> Float,
): Modifier = onPlaced { stills.place(itemId, it) }
    .graphicsLayer {
        // A zoomed or shrunk media no longer covers its own still.
        val uncovered = viewer.zoom.zoomed && itemId == viewer.media?.itemId
        alpha = when {
            viewer.flying -> 1f
            uncovered -> 0f
            else -> 1f - dismissFraction(viewer.flight.pulledAway)
        }
    }
    .drawWithContent {
        val at = stills.of(itemId)
        if (!viewer.flying || at == null) return@drawWithContent drawContent()
        val row = viewer.flightRow(screen, stills, clip, pull()) ?: return@drawWithContent
        if (itemId == row.shownId && screen.shown === viewer) screen.drawnFlight = row.frame
        val offset = viewer.pager.rowOffset(viewer.pageOf(itemId)) ?: return@drawWithContent
        val drawn = viewer.placeInRow(screen, row, itemId, at.box().translate(-offset, 0f), pull()) ?: return@drawWithContent
        drawInFlightRow(row, drawn, at.positionInRoot()) { this@drawWithContent.drawContent() }
    }

// The shown page flies in its flight rect; every other page keeps its place in the pager row beside it, a pitch that shrinks
// with the flight per page, and shows only inside the shown page's rect.
private class FlightRow(val shownId: String, val frame: Rect, val shift: Float)

private fun MediaViewerState.flightRow(screen: MediaScreen, stills: PageStills, clip: FlightClip?, pull: Float): FlightRow? {
    val shownId = shown?.id ?: return null
    val laid = stills.of(shownId) ?: return null
    val offset = pager.rowOffset(pageOf(shownId)) ?: return null
    val rest = laid.box().translate(-offset, 0f)
    val flown = flownRect(screen, rest, pull)
    val shift = (pager.restPitch - rest.width + (clip?.visibleIn(flown) ?: flown).width) / pager.restPitch
    return FlightRow(shownId, flown.translate(offset * shift, 0f), shift)
}

private fun MediaViewerState.placeInRow(screen: MediaScreen, row: FlightRow, itemId: String, rest: Rect, pull: Float): Rect? {
    val offset = pager.rowOffset(pageOf(itemId)) ?: return null
    return flownRect(screen, rest, pull).translate(offset * row.shift, 0f)
}

// The still and the media of the shown page share the flight rect, so the rounded outline is clipped once over both and
// antialiases once; each of them draws unclipped inside it.
@Composable
private fun BoxScope.FlightOutline(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    clip: FlightClip?,
    pull: () -> Float,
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
                    val outline = Path.combine(
                        PathOperation.Intersect,
                        clip!!.overlayPath(Rect(Offset.Zero, local.size), this),
                        clip.shapeIn(local.size, layoutDirection, this),
                    ).apply { translate(local.topLeft) }
                    drawWithin(outline) { this@drawWithContent.drawContent() }
                }
                if (at != null) drawLifted(viewer, at)
            },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

// The clip is applied once, when the layer is composited: without the layer every draw under it would antialias the same edge
// again. The bounds of saveLayer are a size hint, not a clip.
private fun DrawScope.drawWithin(outline: Path, draw: DrawScope.() -> Unit) = clipPath(outline) {
    drawIntoCanvas { canvas ->
        canvas.saveLayer(outline.getBounds(), Paint())
        draw()
        canvas.restore()
    }
}

private fun DrawScope.drawInFlightRow(row: FlightRow, drawn: Rect, at: Offset, draw: DrawScope.() -> Unit) {
    val local = row.frame.translate(-at)
    clipRect(local.left, local.top, local.right, local.bottom) { drawFlown(drawn.translate(-at), Rect(Offset.Zero, size), draw) }
}

private fun LayoutCoordinates.box() = Rect(positionInRoot(), size.toSize())

// A hit anywhere in a subtree ends the hit test of the siblings under it, a pager with user scroll off included.
private fun Modifier.touchesPassUnless(holds: () -> Boolean) = this then TouchesPassElement(holds)

private data class TouchesPassElement(val holds: () -> Boolean) : ModifierNodeElement<TouchesPassNode>() {
    override fun create() = TouchesPassNode(holds)

    override fun update(node: TouchesPassNode) {
        node.holds = holds
    }
}

private class TouchesPassNode(var holds: () -> Boolean) :
    Modifier.Node(),
    PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit

    override fun onCancelPointerInput() = Unit

    override fun sharePointerInputWithSiblings() = !holds()
}

private fun MediaViewerState.flownRect(screen: MediaScreen, box: Rect, pull: Float) =
    flight.place(origin, box.translate(0f, -pull), Rect(Offset.Zero, screen.window))

private fun MediaViewerState.shownAlpha(screen: MediaScreen, placed: LayoutCoordinates?): Float {
    val p = flight.p.coerceIn(0f, 1f)
    val end = placed?.takeIf { it.isAttached }?.let { flight.end(origin, it.box(), Rect(Offset.Zero, screen.window)) }
    return if (end != null && end.seen < 1f) vanishWindow(p) else lerp(tileAlpha(), 1f, p)
}

// Measured from a laid page, so a page the pager composes beyond the viewport or heads to before it is laid has its offset too.
private fun PagerState.rowOffset(page: Int): Float? {
    val laid = layoutInfo.visiblePagesInfo.firstOrNull()?.takeIf { page >= 0 } ?: return null
    return laid.offset + (page - laid.index) * restPitch
}

private val PagerState.restPitch get() = (layoutInfo.pageSize + layoutInfo.pageSpacing).toFloat()

// Draws the laid media in the flight's rect: a cover crop of the origin at p 0, the laid fit at p 1, clipped to the morphing outline.
private fun Modifier.flown(
    screen: MediaScreen,
    viewer: MediaViewerState,
    stills: PageStills,
    itemId: String,
    clip: FlightClip?,
    pull: () -> Float,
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
private fun rememberFlightClip(opening: TileOpening): FlightClip? {
    val viewer = opening.viewer ?: return null
    return remember(opening.landsWithDots, viewer) {
        FlightClip(viewer.tileSlot, viewer.screenSlot, { viewer.screenFrame }, { viewer.tileFrame }, !opening.landsWithDots) { viewer.tileInset }
    }
}

internal suspend fun MediaViewerState.followPages() = coroutineScope {
    launch { snapshotFlow { shown?.id }.collect { zoom.reset() } }
    snapshotFlow { pager.isScrollInProgress to (if (pager.isScrollInProgress) pager.targetPage else pager.settledPage) }
        .distinctUntilChanged()
        .collect { pageMoved() }
}

internal suspend fun MediaViewerState.restartsOnReturn(playback: SeriesPlayback, file: String?, players: MediaPlayers) {
    snapshotFlow { pager.currentPage == pageOf(playback.id) }.collect { back ->
        if (back && playback.ended && !playback.keptEnded) playback.restart()
        if (!back) {
            if (playback.ended && file != null) players.rewindEnded(file)
            playback.keptEnded = false
        }
    }
}

internal val TileShape.morphsInFlight: RoundedPolygon? get() = if (this == TileShape.TILE_SHAPE_COOKIE || this == TileShape.TILE_SHAPE_CLOVER) polygon else null

// Being hit is what keeps touches from the screens below. Consuming them too would cancel the drags of the stage's controls:
// Compose drag detectors give up during touch slop on a move a parent consumed.
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.swallowTouches() = awaitPointerEventScope {
    while (true) awaitPointerEvent()
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.closeOnTapOutside(lightbox: IntRect, close: () -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (lightbox.contains(down.position.round())) return@awaitEachGesture
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
        if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
        if (change.changedToUp()) {
            if (!lightbox.contains(change.position.round())) close()
            return@awaitEachGesture
        }
    }
}

internal fun lightboxSize(window: DpSize): DpSize? {
    if (window.width < LightboxMinWindow.width || window.height < LightboxMinWindow.height) return null
    val height = window.height * LIGHTBOX_HEIGHT_SHARE
    return DpSize(height * LIGHTBOX_ASPECT, height)
}

internal fun Modifier.placedAt(rect: IntRect) = layout { measurable, constraints ->
    val placeable = measurable.measure(Constraints.fixed(rect.width, rect.height))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(rect.left, rect.top) }
}

private fun dismissFraction(dy: Float) = (dy / DISMISS_FULL).coerceIn(0f, 1f)

internal expect val ModulatedAlphaReachesNestedLayers: Boolean
