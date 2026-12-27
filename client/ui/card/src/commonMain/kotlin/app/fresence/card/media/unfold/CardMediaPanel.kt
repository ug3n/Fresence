package app.fresence.card.media.unfold

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.fresence.card.media.SeriesPager
import app.fresence.card.media.ViewerShownMedia
import app.fresence.card.media.aspect
import app.fresence.card.media.fadesWithItsTile
import app.fresence.card.media.pageStill
import app.fresence.card.media.rememberFlightClip
import app.fresence.card.media.rememberStageActions
import app.fresence.card.media.stageTouches
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.aspect
import app.fresence.card.tile.cardAmbient
import app.fresence.card.tile.claimsHold
import app.fresence.card.tile.rememberClipStill
import app.fresence.card.tile.stillSide
import app.fresence.uikit.position
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.Motion
import kotlin.math.roundToInt

const val CARD_MEDIA_PHOTO = "card_media_photo"

fun Density.unfoldSizes() = UnfoldSizes(
    cell = 72.dp.toPx(),
    cellHeight = 56.dp.toPx(),
    cellGap = 8.dp.toPx(),
    gap = 12.dp.toPx(),
    inset = 12.dp.toPx(),
    arrow = 28.dp.toPx(),
    edge = 16.dp.toPx(),
    minPhoto = 160.dp.toPx(),
    controls = 56.dp.toPx(),
)

private val ShapeEase = Motion.disclose(visibilityThreshold = 0.001f)

@Composable
private fun SeriesItem.shownAspect(stillSide: Int): Float = when (this) {
    is SeriesItem.Reel -> post.aspect(rememberClipStill(post, file, stillSide))
    is SeriesItem.Shot -> aspect() ?: 1f
}

@Composable
fun CardMediaPanel(place: CardMediaPlace, modifier: Modifier = Modifier) {
    val screen = LocalMediaScreen.current ?: return
    DisposableEffect(place) { onDispose { place.viewer?.takeIf { it.showing }?.showFullScreen(false) } }
    val viewer = place.viewer?.takeIf { it.phase.fullScreen } ?: return
    val opening = viewer.tile.opening ?: return
    val playback = opening.series ?: return
    val sizes = with(LocalDensity.current) { unfoldSizes() }
    val stillSide = opening.stillSide()
    key(viewer) {
        val shapes = opening.items.associate { item -> key(item.id) { item.id to item.shownAspect(stillSide) } }
        remember { shapes.also { place.openedShapes = it } }
        val eased = shapes.mapValues { (id, aspect) -> key(id) { animateFloatAsState(aspect, ShapeEase) } }
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val width = constraints.maxWidth
            val limit = place.lift?.photoLimit ?: Float.POSITIVE_INFINITY
            val unfold = {
                val posts = viewer.items().map { item -> viewer.drawnOn(item).let { it.unfolds(eased[it.id]?.value ?: 1f, sizes) } }
                Unfold(width.toFloat(), foot = 0f, posts, limit, sizes, place.room)
            }
            val photo = { unfold().photo(viewer.pager.position) }
            val tallest = tallestPost(width.toFloat(), opening.items.map { it.unfolds(shapes.getValue(it.id), sizes) })
                .coerceAtLeast(sizes.postRoom(place.room, opening.items.size)).coerceAtMost(limit)
            val strip = if (opening.items.size > 1) rememberThumbStrip(viewer, opening.items.size, width, sizes) else null
            DisposableEffect(place, strip) {
                place.wheel = strip?.wheel
                onDispose { place.wheel = null }
            }
            val flips = if (strip == null) Modifier else Modifier.flipsPosts(strip)
            Box(Modifier.reaching { unfold().bottom(viewer.pager.position) }.onPlaced { place.panel = it }.then(flips)) {
                if (strip != null) {
                    ThumbStrip(strip, viewer, opening.items, place, Modifier.standingAt { unfold().row ?: Rect.Zero })
                }
                CompositionLocalProvider(LocalViewerDecodeSize provides IntSize(width, tallest.roundToInt().coerceAtLeast(1))) {
                    val pointed = remember { MutableInteractionSource() }
                    Box(Modifier.standingAt(photo).hoverable(pointed).testTag(CARD_MEDIA_PHOTO)) {
                        FlyingPhoto(screen, viewer, opening)
                        PhotoTouches(opening, playback)
                        PhotoChrome(viewer, opening, playback, pointed)
                    }
                    ClipBar(
                        viewer,
                        opening,
                        playback,
                        Modifier.standingAt { unfold().controls(viewer.pager.position) },
                    )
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
private fun BoxScope.PhotoTouches(opening: TileOpening, playback: SeriesPlayback) {
    val haptics = rememberHaptics()
    val armed = remember(haptics) { Armed(haptics) }
    val actions = rememberStageActions(opening, playback, fullscreen = true, haptics)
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
