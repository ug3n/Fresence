
package app.fresence.card.media

import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.graphics.shapes.RoundedPolygon
import app.fresence.card.media.dust.ViewerClouds
import app.fresence.card.media.dust.turnsToDust
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.backdrop
import app.fresence.card.tile.placed
import app.fresence.card.tile.polygon
import app.fresence.card.tile.stillSide
import app.fresence.media.FlightClip
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.media.MediaPlayers
import app.fresence.media.SlotShape
import app.fresence.media.ViewerPhase
import app.fresence.media.mediaSlot
import app.fresence.uikit.BackHandler
import app.fresence.uikit.closesOnTapOutside
import app.fresence.uikit.rememberFocusOnShow
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.scroll.keepsWheelLatched
import app.fresence.uikit.snapshot.snapshotFlow
import fresence.content.v1.TileShape
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
internal fun rememberMediaScreen(): MediaScreen {
    val flights = rememberCoroutineScope()
    return remember { MediaScreen(flights) }
}

fun interface SystemBars {
    fun lightIcons(): () -> Unit
}

internal val UntouchedSystemBars = SystemBars { {} }

@Composable
internal fun LightSystemBarIcons(screen: MediaScreen, bars: SystemBars) {
    if (screen.overlays.isEmpty()) return
    DisposableEffect(bars) {
        val restore = bars.lightIcons()
        onDispose { restore() }
    }
}

@Composable
internal fun MediaScreenHost(screen: MediaScreen) {
    MaterialTheme(colorScheme = app.fresence.uikit.theme.LocalDarkColorScheme.current) {
        val lightbox = windowHoldsLightbox()
        CompositionLocalProvider(
            LocalViewerSide provides if (lightbox) LightboxMediaSide else 0.dp,
            LocalViewerCorner provides if (lightbox) RoundedTileRadius else ScreenMediaCorner,
        ) {
            for (viewer in screen.overlays) key(viewer) { MediaScreenHost(screen, viewer) }
            ScreenChromeLayer(screen)
        }
    }
}

@Composable
private fun ScreenChromeLayer(screen: MediaScreen) {
    val viewer = screen.position.viewer ?: return
    val flight = { screen.position.viewer?.flight }
    BoxWithConstraints(Modifier.fillMaxSize().then(if (screen.takesInput(viewer)) Modifier else Modifier.touchesPassUnless { false })) {
        if (lightboxSize(DpSize(maxWidth, maxHeight)) != null) return@BoxWithConstraints
        ScreenChrome(
            screen,
            screen.position,
            Modifier.fadesWhilePulled({ chromeWindow(flight()?.p ?: 0f) }) { flight()?.pulledAway ?: 0f },
        )
    }
}

internal val FadesEachDraw = if (ModulatedAlphaReachesNestedLayers) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto

private fun Modifier.fadesWhilePulled(arrived: () -> Float = { 1f }, away: () -> Float) = graphicsLayer {
    alpha = arrived() * (1f - dismissFraction(away()))
    compositingStrategy = FadesEachDraw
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
    val focus = rememberFocusOnShow()
    LaunchedEffect(screen, focus) { screen.focusLost.collect { focus.requestFocus() } }
    Box(Modifier.focusRequester(focus).focusable())
}

internal fun Modifier.cardViewerInput(screen: MediaScreen): Modifier = onPlaced { screen.laid = it }
    .onFocusChanged { if (!it.hasFocus) screen.focusLost.tryEmit(Unit) }
    .onKeyEvent { event -> screen.keys?.let { it.keyEvent(event) || event.key == Key.Escape } == true }
    .closesOnTapOutside(
        key = screen,
        inside = { at -> screen.carded?.place?.let { place -> screen.laid?.let { place.holds(it, at) } } != false },
        close = { if (!screen.popup.dismiss()) screen.carded?.showFullScreen(false) },
    )
    .keepsWheelLatched(screen) { screen.carded?.takeIf { it.showing }?.place?.wheel }

// The current page flies between its origin and the screen on the viewer's one flight; neighbours and the backdrop fade with it.
@Composable
private fun ViewerOverlay(screen: MediaScreen, viewer: MediaViewerState) {
    val opening = viewer.tile.opening ?: return
    val playback = opening.series ?: return
    val flight = viewer.flight
    val dismiss = flight.pull
    var frame by remember { mutableStateOf<Rect?>(null) }
    var laid by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    val clip = rememberFlightClip(opening)
    val stills = remember { PageStills() }
    val pull = { dismiss.value.round().toOffset() }
    BackHandler(enabled = screen.takesInput(viewer) || !viewer.showing) { playback.fullscreen = false }
    BoxWithConstraints(
        Modifier.fillMaxSize().sharesTheScreen(screen, viewer),
    ) {
        val box = lightboxSize(DpSize(maxWidth, maxHeight))
        val stage = box?.let { size ->
            val px = with(density) { IntSize(size.width.roundToPx(), size.height.roundToPx()) }
            IntRect(Alignment.Center.align(px, IntSize(constraints.maxWidth, constraints.maxHeight), LayoutDirection.Ltr), px)
        }
        val screenRest = if (stage == null) rememberScreenMediaRest(constraints.maxHeight) else null
        val decodeSize = stage?.size ?: IntSize(constraints.maxWidth, constraints.maxHeight)
        ViewerBackdrop(screen, viewer, stage) { if (!screen.popup.dismiss()) playback.fullscreen = false }
        Box(if (box == null) Modifier.fillMaxSize() else Modifier.align(Alignment.Center).size(box)) {
            Box(
                Modifier.fillMaxSize().offset { dismiss.value.round() }.fadesWithItsTile(screen, viewer) { laid },
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalViewerDecodeSize provides decodeSize) {
                    ViewerMediaSpace(opening.mediaFooter, framed = stage != null, cut = { !viewer.flying }) {
                        FlightOutline(screen, viewer, stills, clip, pull) {
                            FadesInPlace(screen, viewer, screenRest, opening.stillSide()) {
                                SeriesPager(
                                    opening,
                                    viewer.pager,
                                    cropped = false,
                                    shownId = { null },
                                    shape = SlotShape.rounded(LocalViewerCorner.current),
                                    eachStill = { item -> Modifier.restsOn(screenRest).pageStill(screen, viewer, stills, item.id, clip, pull) },
                                    stillZoom = { viewer.leftPose(it.id)?.scale ?: 1f },
                                )
                                val placement = Modifier.onPlaced { placed ->
                                    laid = placed
                                    frame =
                                        placed.boundsInRoot().translate(
                                            -(stage?.topLeft?.toOffset() ?: Offset.Zero),
                                        ).translate(-pull())
                                }
                                ViewerShownMedia(screen, viewer, restOverWindow(stage, screenRest), stills, clip, pull, placement) { laid }
                            }
                        }
                    }
                }
                ViewerClouds(viewer.dust, Modifier.graphicsLayer { alpha = if (viewer.flyingBack) viewer.flight.p.coerceIn(0f, 1f) else 1f })
            }
            ViewerStageLayer(screen, viewer, opening, frame, framed = stage != null)
        }
    }
}

private fun Modifier.sharesTheScreen(screen: MediaScreen, viewer: MediaViewerState): Modifier = this
    .touchesPassUnless { screen.takesInput(viewer) }
    .then(if (screen.takesInput(viewer)) Modifier.holdsTouches() else Modifier)

@Composable
private fun ViewerStageLayer(screen: MediaScreen, viewer: MediaViewerState, opening: TileOpening, frame: Rect?, framed: Boolean) {
    val flight = viewer.flight
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().fadesWhilePulled { flight.pulledAway }) {
        CompositionLocalProvider(LocalStageReach provides screen.takesInput(viewer)) {
            MediaStage(opening, fullscreen = true, frame, framed)
            if (framed) {
                val arrives = Modifier.graphicsLayer { alpha = chromeWindow(flight.p) }
                ViewerChrome(opening, viewer.tile.owner, arrives, mediaWidth = frame?.let { with(density) { it.width.toDp() } } ?: Dp.Infinity)
            }
        }
    }
}

@Composable
private fun ViewerBackdrop(screen: MediaScreen, viewer: MediaViewerState, stage: IntRect?, close: () -> Unit) {
    val flight = viewer.flight
    val kept = { 1f - dismissFraction(flight.pulledAway) }
    val backdrop = remember(viewer) { { kept() * flight.p.coerceIn(0f, 1f) } }
    val surface = MaterialTheme.colorScheme.surface
    if (stage == null) {
        DisposableEffect(screen, backdrop) {
            screen.backdrops += backdrop
            onDispose { screen.backdrops -= backdrop }
        }
    }
    Box(
        Modifier.fillMaxSize()
            .then(if (viewer.showing && stage != null) Modifier.closesOnTapOutside(stage, { stage.contains(it.round()) }, close) else Modifier)
            .drawBehind {
                if (stage == null) {
                    drawRect(surface, alpha = backdrop())
                } else {
                    drawRect(ViewerBackdropColor, alpha = LIGHTBOX_SCRIM_ALPHA * backdrop())
                    drawRoundRect(
                        ViewerBackdropColor,
                        stage.topLeft.toOffset(),
                        stage.size.toSize(),
                        CornerRadius(LightboxCorner.toPx()),
                        alpha = boxWindow(flight.p) * kept(),
                    )
                }
            },
    ) {}
}

internal class MediaRest(val corner: Dp, val fillsItsBox: Boolean, val onScreen: ScreenMediaRest? = null, val zoomRoom: (LayoutCoordinates) -> Rect)

@Composable
private fun restOverWindow(stage: IntRect?, onScreen: ScreenMediaRest?): MediaRest = MediaRest(LocalViewerCorner.current, fillsItsBox = false, onScreen) {
    if (stage == null) it.windowRoom() else Rect(Offset.Zero, it.size.toSize())
}

@Composable
internal fun ViewerShownMedia(
    screen: MediaScreen,
    viewer: MediaViewerState,
    rest: MediaRest,
    stills: PageStills,
    clip: FlightClip?,
    pull: () -> Offset,
    modifier: Modifier = Modifier,
    laid: () -> LayoutCoordinates?,
) {
    val opening = viewer.tile.opening ?: return
    val media = viewer.media ?: return
    Box(
        (media.aspect?.takeUnless { rest.fillsItsBox }?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
            .restsOn(rest.onScreen)
            .then(modifier)
            .onPlaced { coordinates ->
                viewer.zoomCoordinates = coordinates
                viewer.screenFrame = coordinates.size.toSize()
                viewer.zoom.fit(coordinates.size.toSize(), rest.zoomRoom(coordinates))
            }
            .then(
                if (viewer.place != null) Modifier else Modifier.onPage(viewer.pager, opening, media.itemId) { viewer.flying && laid()?.isAttached == true },
            )
            .flown(screen, viewer, stills, media.itemId, clip, pull, laid)
            .mediaZoom(viewer)
            .graphicsLayer { alpha = maxOf(viewer.dust.nextArrived, if (viewer.flyingBack) 1f - viewer.flight.p else 0f) }
            .turnsToDust(viewer.dust)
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
    var before = shown?.id
    launch { snapshotFlow { shown?.id }.collect { id -> resetZoom(leaving = before).also { before = id } } }
    launch { snapshotFlow { zoom.zoomed }.drop(1).collect { if (it == controls) toggleControls() } }
    snapshotFlow { paging to (if (paging) heading else at) }
        .distinctUntilChanged()
        .collect { pageMoved() }
}

internal suspend fun MediaViewerState.restartsOnReturn(playback: SeriesPlayback, file: String?, players: MediaPlayers) {
    snapshotFlow { presenceOf(playback.id) }.collect { presence ->
        if (presence == PagePresence.Current && phase !is ViewerPhase.Opening && playback.ended && !playback.keptEnded) playback.restart()
        if (presence == PagePresence.Gone) {
            if (playback.ended && file != null) players.rewindEnded(file)
            playback.keptEnded = false
        }
    }
}

private enum class PagePresence { Current, FadingOut, Gone }

private fun MediaViewerState.presenceOf(id: String): PagePresence = when {
    itemAt(pager.currentPage)?.id == id -> PagePresence.Current
    (stacked || stack.fading) && id in stack.drawn -> PagePresence.FadingOut
    else -> PagePresence.Gone
}

internal val TileShape.morphsInFlight: RoundedPolygon? get() = if (this == TileShape.TILE_SHAPE_COOKIE || this == TileShape.TILE_SHAPE_CLOVER) polygon else null

// Being hit is what keeps touches from the screens below. Consuming them too would cancel the drags of the stage's controls:
// Compose drag detectors give up during touch slop on a move a parent consumed.
internal fun Modifier.holdsTouches() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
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

@Composable
internal expect fun windowSystemBars(): SystemBars
