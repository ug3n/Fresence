package app.fresence.card.media.unfold

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toSize
import app.fresence.card.media.FlightOutline
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.LocalViewerDecodeSize
import app.fresence.card.media.MediaRest
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.PageStills
import app.fresence.card.media.PlaybackFailedPill
import app.fresence.card.media.SeekMeter
import app.fresence.card.media.SeriesPager
import app.fresence.card.media.ViewerShownMedia
import app.fresence.card.media.aspect
import app.fresence.card.media.chromeWindow
import app.fresence.card.media.fadesOffPage
import app.fresence.card.media.fadesWithItsTile
import app.fresence.card.media.onPage
import app.fresence.card.media.pageStill
import app.fresence.card.media.rememberFlightClip
import app.fresence.card.media.rememberStageActions
import app.fresence.card.media.stageTouches
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.ToggleGlyph
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.uikit.position
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.LocalDarkColorScheme
import kotlin.math.roundToInt

const val CARD_MEDIA_PHOTO = "card_media_photo"

private val PhotoCorner = 28.dp
private val PhotoInset = 16.dp
private val MeterHeight = 48.dp

fun Density.unfoldSizes() = UnfoldSizes(
    cell = 72.dp.toPx(),
    cellHeight = 56.dp.toPx(),
    cellGap = 8.dp.toPx(),
    gap = 12.dp.toPx(),
    inset = 12.dp.toPx(),
    arrow = 28.dp.toPx(),
    edge = 16.dp.toPx(),
    minPhoto = 160.dp.toPx(),
)

internal fun MediaViewerState.unfold(width: Float, photoLimit: Float, sizes: UnfoldSizes) =
    Unfold(width, foot = 0f, items().map { drawnOn(it).aspect() ?: 1f }, photoLimit, sizes)

@Composable
fun CardMediaPanel(place: CardMediaPlace, modifier: Modifier = Modifier) {
    val screen = LocalMediaScreen.current ?: return
    val viewer = place.viewer?.takeIf { it.phase.fullScreen } ?: return
    val opening = viewer.tile.opening ?: return
    val playback = opening.series ?: return
    val sizes = with(LocalDensity.current) { unfoldSizes() }
    key(viewer) {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val width = constraints.maxWidth
            val limit = place.lift?.photoLimit ?: Float.POSITIVE_INFINITY
            val unfold = { viewer.unfold(width.toFloat(), limit, sizes) }
            val photo = { unfold().photo(viewer.pager.position) }
            val tallest = tallestPhoto(width.toFloat(), opening.items.map { it.aspect() ?: 1f }).coerceAtMost(limit)
            val strip = if (opening.items.size > 1) rememberThumbStrip(viewer, opening.items.size, width, sizes) else null
            Box(Modifier.reaching { photo().bottom }.then(if (strip == null) Modifier else Modifier.flipsPosts(strip))) {
                CompositionLocalProvider(LocalViewerDecodeSize provides IntSize(width, tallest.roundToInt().coerceAtLeast(1))) {
                    Box(Modifier.standingAt(photo).testTag(CARD_MEDIA_PHOTO)) {
                        FlyingPhoto(screen, viewer, opening)
                        PhotoTouches(viewer, opening, playback)
                        ClipControls(viewer, opening, playback)
                    }
                }
                if (strip != null) {
                    ThumbStrip(strip, viewer, opening.items, { place.p }, Modifier.standingAt { unfold().row ?: Rect.Zero })
                }
            }
        }
    }
}

@Composable
private fun BoxScope.FlyingPhoto(screen: MediaScreen, viewer: MediaViewerState, opening: TileOpening) {
    val clip = rememberFlightClip(opening)
    val stills = remember { PageStills() }
    var laid by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val neverPulled = { 0f }
    val rest = remember { MediaRest(PhotoCorner, fillsItsBox = true) { Rect(Offset.Zero, it.size.toSize()) } }
    Box(
        Modifier.matchParentSize().graphicsLayer {
            shape = RoundedCornerShape(PhotoCorner)
            this.clip = !viewer.flying
        }.fadesWithItsTile(screen, viewer) { laid },
    ) {
        FlightOutline(screen, viewer, stills, clip, neverPulled) {
            SeriesPager(
                opening,
                viewer.pager,
                cropped = true,
                shownId = { null },
                eachStill = { item -> Modifier.pageStill(screen, viewer, stills, item.id, clip, neverPulled) },
            )
            ViewerShownMedia(screen, viewer, rest, stills, clip, neverPulled, Modifier.onPlaced { laid = it }) { laid }
        }
    }
}

@Composable
private fun BoxScope.PhotoTouches(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback) {
    val haptics = rememberHaptics()
    val armed = remember(haptics) { Armed(haptics) }
    val actions = rememberStageActions(opening, playback, fullscreen = true, haptics)
    if (!viewer.showing) return
    Box(
        Modifier.matchParentSize()
            .semantics {
                onClick {
                    actions.tap()
                    true
                }
            }
            .claimsHold(cardAmbient().claims)
            .stageTouches(actions, dismiss = null, armed, haptics) { null },
    )
}

@Composable
private fun BoxScope.ClipControls(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback) {
    val arrives = Modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) }
    val onPage = Modifier.align(Alignment.Center).onPage(viewer.pager, opening, playback.id).then(arrives)
    key(playback) { ToggleGlyph(playback, onPage) }
    PlaybackFailedPill(playback.failed, onPage)
    val clip = opening.items.firstOrNull { it.id == playback.id } as? SeriesItem.Reel
    if (clip?.file == null) return
    key(playback) {
        SeekMeter(
            playback,
            LocalDarkColorScheme.current.primary,
            Modifier.align(Alignment.BottomCenter).fadesOffPage(viewer.pager, opening, playback.id).then(arrives)
                .padding(horizontal = PhotoInset).fillMaxWidth().height(MeterHeight),
        )
    }
}

private fun Modifier.reaching(bottom: () -> Float) = layout { measurable, constraints ->
    val height = bottom().roundToInt()
    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
    layout(constraints.maxWidth, height) { placeable.place(0, 0) }
}

internal fun Modifier.standingAt(rect: () -> Rect) = layout { measurable, constraints ->
    val at = rect().roundToIntRect()
    val placeable = measurable.measure(Constraints.fixed(at.width, at.height))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(at.left, at.top) }
}
