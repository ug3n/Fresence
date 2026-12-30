package app.fresence.card.media.unfold

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.TileGap
import app.fresence.card.media.FlightOutline
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.LocalViewerDecodeSize
import app.fresence.card.media.MediaRest
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.PageStills
import app.fresence.card.media.SeriesPages
import app.fresence.card.media.SeriesStill
import app.fresence.card.media.ViewerShownMedia
import app.fresence.card.media.aspect
import app.fresence.card.media.drawnInStack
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
import app.fresence.uikit.blockTouches
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.theme.Armed
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.SettleValue
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

const val CARD_MEDIA_PHOTO = "card_media_photo"

/** A thumbnail takes one cell of the tile grid of a card [width] pixels wide. */
fun Density.unfoldSizes(width: Float): UnfoldSizes {
    val inset = 12.dp.toPx()
    val gap = TileGap.toPx()
    val cell = ((width - 2 * inset - gap * (GRID_COLUMNS - 1)) / GRID_COLUMNS).coerceAtLeast(0f)
    return UnfoldSizes(
        cell = cell,
        cellHeight = cell,
        cellGap = gap,
        gap = gap,
        inset = inset,
        arrow = 28.dp.toPx(),
        edge = 16.dp.toPx(),
        minPhoto = 160.dp.toPx(),
        actions = 56.dp.toPx(),
    )
}

private const val FILLS_WITHIN = 0.02f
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
    val density = LocalDensity.current
    val stillSide = opening.stillSide()
    key(viewer) {
        val shapes = opening.items.associate { item -> key(item.id) { item.id to item.shownAspect(stillSide) } }
        remember { shapes.also { place.openedShapes = it } }
        val eased = shapes.mapValues { (id, aspect) -> key(id) { animateFloatAsState(aspect, ShapeEase) } }
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val width = constraints.maxWidth
            val sizes = remember(density, width) { density.unfoldSizes(width.toFloat()) }
            val limit = place.lift?.photoLimit ?: Float.POSITIVE_INFINITY
            val under = sizes.underPhoto(own = opening.ownActions != null)
            val mediaWidth = sizes.photoWidth(width.toFloat())
            val tallest = tallestPost(mediaWidth, opening.items.map { UnfoldPost(shapes.getValue(it.id)) }).coerceAtMost(limit - under)
            val drawn = remember { DrawnRoom() }
            val settling = rememberRoomSettling(opening.items.map { it.id }, drawn)
            val unfold = {
                val posts = viewer.items().map { item -> UnfoldPost(eased[item.id]?.value ?: 1f) }
                Unfold(width.toFloat(), foot = 0f, posts, limit, sizes, under, settling.now())
            }
            val pictures = UnfoldedPictures(viewer, unfold) { eased[it]?.value ?: 1f }
            val strip = if (opening.items.size > 1) rememberThumbStrip(viewer, opening.items.size, width, sizes) else null
            DisposableEffect(place, strip) {
                place.wheel = strip?.wheel
                onDispose { place.wheel = null }
            }
            val flips = if (strip == null) Modifier else Modifier.flipsPosts(strip)
            val reach = {
                val shown = unfold()
                drawn.room = shown.taken(viewer.drawnPages())
                shown.bottom(viewer.drawnPages())
            }
            // Takes every press on the card under the post, where the closed card's faded tiles still stand.
            Box(Modifier.reaching(reach).onPlaced { place.panel = it }.blockTouches().then(flips)) {
                if (strip != null) {
                    ThumbStrip(strip, viewer, opening.items, place, Modifier.standingAt { unfold().row ?: Rect.Zero })
                }
                val decode = IntSize(mediaWidth.roundToInt().coerceAtLeast(1), tallest.roundToInt().coerceAtLeast(1))
                CompositionLocalProvider(LocalViewerDecodeSize provides decode) {
                    UnfoldedPhoto(screen, viewer, opening, playback, pictures)
                    OwnRow(viewer, opening, playback, Modifier.standingAt { pictures.unfold().actions(viewer.drawnPages()) })
                }
            }
        }
    }
}

private class RoomSettling(private val from: UnfoldRoom?, private val part: SettleValue) {
    private var started by mutableStateOf(false)

    fun now(): UnfoldSettling? = from?.let { UnfoldSettling(it, if (started) part.value else 1f) }

    suspend fun settle() {
        if (from == null) return
        part.follow(1f)
        started = true
        part.settleTo(0f)
    }
}

/** What the last layout gave the thumbnails and the post. */
private class DrawnRoom {
    var room: UnfoldRoom? = null
}

@Composable
private fun rememberRoomSettling(posts: List<String>, drawn: DrawnRoom): RoomSettling {
    val part = rememberSettle(0f, Motion.panel(Motion.RestFraction))
    val settling = remember(posts) { RoomSettling(drawn.room, part) }
    LaunchedEffect(settling) { settling.settle() }
    return settling
}

private class UnfoldedPictures(private val viewer: MediaViewerState, val unfold: () -> Unfold, private val aspect: (id: String) -> Float) {
    fun frame(): Rect = unfold().photo(viewer.drawnPages())

    fun picture(id: String?): Rect = unfold().picture(page(id))

    /** Where the drawn posts' pictures stand side to side inside [frame], in its coordinates. */
    fun fitted(): Rect {
        val frame = frame()
        val drawn = viewer.stack.drawn
        val taken = drawn.entries.sumOf { (id, share) -> (picture(id).let { min(it.width, it.height * aspect(id)) } * share).toDouble() }
        val width = (taken / drawn.values.sum().coerceAtLeast(Float.MIN_VALUE)).toFloat()
        val side = (frame.width - width) / 2
        return Rect(side, 0f, side + width, frame.height)
    }

    fun covering(id: String?): Rect = unfold().covering(page(id), viewer.drawnPages())

    private fun page(id: String?): Int = id?.let(viewer::pageOf)?.coerceAtLeast(0) ?: 0

    fun corner(id: String?): Dp {
        val fills = id != null && picture(id).let { abs(it.width / it.height / aspect(id) - 1f) < FILLS_WITHIN }
        return if (fills) PhotoCorner else 0.dp
    }
}

@Composable
private fun UnfoldedPhoto(screen: MediaScreen, viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, pictures: UnfoldedPictures) {
    Box(Modifier.standingAt(pictures::frame).testTag(CARD_MEDIA_PHOTO)) {
        FlyingPhoto(screen, viewer, opening, pictures::covering, pictures.corner(viewer.shown?.id))
        PhotoTouches(opening, playback)
        PhotoChrome(viewer, opening, playback, pictures::fitted)
    }
}

@Composable
private fun BoxScope.FlyingPhoto(screen: MediaScreen, viewer: MediaViewerState, opening: TileOpening, picture: (id: String?) -> Rect, corner: Dp) {
    val clip = rememberFlightClip(opening)
    val stills = remember { PageStills() }
    var laid by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val neverPulled = { Offset.Zero }
    val rest = remember(corner) { MediaRest(corner, fillsItsBox = false) { Rect(Offset.Zero, it.size.toSize()) } }
    Box(
        Modifier.matchParentSize().graphicsLayer {
            shape = RoundedCornerShape(PhotoCorner)
            this.clip = !viewer.flying
        }.fadesWithItsTile(screen, viewer) { laid },
    ) {
        FlightOutline(screen, viewer, stills, clip, neverPulled) {
            SeriesPages(opening, viewer.pager, gap = 0.dp) {}
            val order by remember(viewer) { derivedStateOf(structuralEqualityPolicy()) { viewer.stack.drawn.keys.toList() } }
            val side = opening.stillSide()
            opening.items.forEachIndexed { page, item ->
                val holdsMedia = item.id == viewer.media?.itemId
                if (item.id !in order && !holdsMedia && abs(page - viewer.heading) > 1) return@forEachIndexed
                key(item.id) {
                    Box(Modifier.matchParentSize().zIndex(order.indexOf(item.id).toFloat()).drawnInStack(screen, viewer, item.id)) {
                        val stands = Modifier.matchParentSize().standingAt { picture(item.id) }
                        Box(stands, Alignment.Center) {
                            SeriesStill(item, cropped = false, side, Modifier.pageStill(screen, viewer, stills, item.id, clip, neverPulled))
                        }
                        if (holdsMedia) {
                            Box(stands, Alignment.Center) {
                                ViewerShownMedia(screen, viewer, rest, stills, clip, neverPulled, Modifier.onPlaced { laid = it }) { laid }
                            }
                        }
                    }
                }
            }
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
