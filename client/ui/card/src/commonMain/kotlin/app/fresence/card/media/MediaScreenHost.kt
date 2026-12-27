
package app.fresence.card.media

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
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
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.scroll.keepsWheelLatched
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

@Composable
internal fun CardViewerKeys(screen: MediaScreen) {
    screen.carded?.let { key(it) { CardViewerKeys(screen, it) } }
}

@Composable
private fun CardViewerKeys(screen: MediaScreen, viewer: MediaViewerState) {
    val opening = viewer.tile.opening ?: return
    val playback = opening.series ?: return
    val actions = rememberStageActions(opening, playback, fullscreen = true, rememberHaptics())
    DisposableEffect(screen, actions) {
        screen.keys = actions
        onDispose { if (screen.keys === actions) screen.keys = null }
    }
    BackHandler { viewer.showFullScreen(false) }
    val onOpen = rememberFocusOnShow()
    val onceAFocusedControlIsGone = rememberFocusOnShow(shown = !screen.focused)
    Box(Modifier.focusRequester(onOpen).focusRequester(onceAFocusedControlIsGone).focusable())
}

internal fun Modifier.cardViewerInput(screen: MediaScreen): Modifier = onPlaced { screen.laid = it }
    .onFocusChanged { screen.focused = it.hasFocus }
    .onKeyEvent { event -> screen.keys?.let { it.keyEvent(event) || event.key == Key.Escape } == true }
    .closesOnTapOutside(
        key = screen,
        inside = { at -> screen.carded?.place?.let { place -> screen.laid?.let { place.holds(it, at) } } != false },
        close = { screen.carded?.showFullScreen(false) },
    )
    .keepsWheelLatched(screen) { screen.carded?.takeIf { it.showing }?.place?.wheel }

private fun Modifier.closesOnTapOutside(key: Any, inside: (Offset) -> Boolean, close: () -> Unit): Modifier =
    pointerInput(key) { closeOnTapOutside(inside, close) }

// The current page flies between its origin and the screen on the viewer's one flight; neighbours and the backdrop fade with it.
@Composable
private fun ViewerOverlay(screen: MediaScreen, viewer: MediaViewerState) {
    val opening = viewer.tile.opening ?: return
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
    BackHandler { playback.fullscreen = false }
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
                            ViewerShownMedia(screen, viewer, restOverWindow(opening, stage), stills, clip, pull, placement) { laid }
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
                viewer.tile.owner,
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
            .then(if (viewer.showing && stage != null) Modifier.closesOnTapOutside(stage, { stage.contains(it.round()) }, close) else Modifier)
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

internal class MediaRest(val corner: Dp, val fillsItsBox: Boolean, val zoomRoom: (LayoutCoordinates) -> Rect)

@Composable
private fun restOverWindow(opening: TileOpening, stage: IntRect?): MediaRest {
    val density = LocalDensity.current
    return MediaRest(LocalViewerCorner.current, fillsItsBox = false) {
        if (stage == null) it.zoomRoom(density, opening.spillBelow) else Rect(Offset.Zero, it.size.toSize())
    }
}

@Composable
internal fun ViewerShownMedia(
    screen: MediaScreen,
    viewer: MediaViewerState,
    rest: MediaRest,
    stills: PageStills,
    clip: FlightClip?,
    pull: () -> Float,
    modifier: Modifier = Modifier,
    laid: () -> LayoutCoordinates?,
) {
    val opening = viewer.tile.opening ?: return
    val media = viewer.media ?: return
    Box(
        (media.aspect?.takeUnless { rest.fillsItsBox }?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
            .then(modifier)
            .onPlaced { coordinates ->
                viewer.zoomCoordinates = coordinates
                viewer.screenFrame = coordinates.size.toSize()
                viewer.zoom.fit(coordinates.size.toSize(), rest.zoomRoom(coordinates))
            }
            .onPage(viewer.pager, opening, media.itemId) { viewer.flying && laid()?.isAttached == true }
            .flown(screen, viewer, stills, media.itemId, clip, pull, laid)
            .mediaZoom(viewer)
            .mediaSlot(viewer.screenSlot, SlotShape.rounded(rest.corner), { it.atZoom(viewer.zoom.pose.scale) }) {
                !rest.fillsItsBox && !viewer.flownOnScreen
            }
            .testTag(MEDIA_ZOOM_TAG),
    ) {
        key(media.itemId) { media.view(true) }
    }
}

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

internal suspend fun MediaViewerState.followPages(playsOnClosed: Boolean = true) = coroutineScope {
    launch { takeEndedStepsAtRest(whenClosed = playsOnClosed) }
    launch { snapshotFlow { shown?.id }.collect { zoom.reset() } }
    snapshotFlow { paging to (if (paging) heading else at) }
        .distinctUntilChanged()
        .collect { pageMoved() }
}

internal suspend fun MediaViewerState.restartsOnReturn(playback: SeriesPlayback, file: String?, players: MediaPlayers) {
    snapshotFlow { pager.currentPage == pageDrawing(playback.id) }.collect { back ->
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

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.closeOnTapOutside(inside: (Offset) -> Boolean, close: () -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (inside(down.position)) return@awaitEachGesture
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
        if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
        if (change.changedToUp()) {
            if (!inside(change.position)) close()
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

internal expect val ModulatedAlphaReachesNestedLayers: Boolean
