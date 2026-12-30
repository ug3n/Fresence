package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.media.strip.FilmStripSize
import app.fresence.uikit.Haptic
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt

internal val PreviewHeight = 44.dp
internal val PreviewInset = (ScreenRowHeight - PreviewHeight) / 2
private val SlimPreview = PreviewHeight
internal val WidePreview = 54.dp
private val PreviewGap = 6.dp
internal val PreviewCorner = PreviewHeight / 2
private val CookieOver = (WidePreview - PreviewHeight) / 2
private val VideoBadge = 18.dp
private val VideoBadgeInset = 7.dp
private val VideoBadgeGlyph = 15.dp
private val Heads = BiasAlignment(0f, -0.6f)
private const val ARRIVED = 0.98f

@Composable
internal fun PostPreviews(viewer: MediaViewerState, friend: TileSite, opening: TileOpening, modifier: Modifier = Modifier) {
    val posts = viewer.postsOf(friend)
    val alone = posts.size < 2
    val beside = viewer.friendsBeside(friend)
    val figured = posts.needFigure()
    if (posts.isEmpty() || !figured && beside == null) return
    val density = LocalDensity.current
    val sizes = remember(density) { with(density) { PreviewSizes(SlimPreview.toPx(), WidePreview.toPx(), PreviewGap.toPx()) } }
    val unrolled = animateFloatAsState(if (viewer.row.scrubs(friend)) 0f else 1f, Motion.panel(Motion.RestFraction))
    val named = nextFriendNamed(viewer.row, friend)
    val pills = beside?.let { pillSizes(it.next) }
    BoxWithConstraints(modifier.height(ScreenRowHeight)) {
        val width = constraints.maxWidth.toFloat()
        val (film, fitted) = density.rowFit(posts, width, sizes, pills)
        val room = remember(fitted) { { fitted.copy(named = named.value) } }
        val laid = remember(viewer, friend, room, sizes, film) {
            derivedStateOf {
                val opened = viewer.postsOf(friend).widths(sizes.wide) { lerp(sizes.wide, film, unrolled.value) }
                laidCells(viewer.row.shares(friend), sizes, opened) { viewer.row.startOf(friend, it, room()) }
            }
        }
        val cells = remember(laid) { derivedStateOf { laid.value.onScreen(width) } }
        val onScreen by remember(cells) { derivedStateOf { cells.value.map { it.at } } }
        val pick = { at: Int -> viewer.row.pick(friend, at, laid.value, room()) }
        val touches = if (alone) Modifier else Modifier.steps(viewer.row, friend, posts.size, pick).scrubs(viewer.row, friend, sizes, room) { laid.value }
        Box(Modifier.fillMaxSize().then(touches)) {
            if (beside != null && fitted.pills != null) FriendPills(viewer, friend, beside, fitted.pills, room)
            Box(Modifier.fillMaxSize().panel { room().panel(laid.value) }) {
                onScreen.forEach { at ->
                    val item = posts.getOrNull(at) ?: return@forEach
                    key(item.id) {
                        Preview(item, { unrolled.value }, onClick = { pick(at) }) { cells.value.firstOrNull { it.at == at } }
                    }
                }
                val playback = opening.series
                val playing = posts.indexOfFirst { it.id == opening.meteredReel?.id }
                if (playback != null && playing >= 0) {
                    key(playback) { FilmControls(playback, { unrolled.value }) { cells.value.firstOrNull { it.at == playing } } }
                }
                val placed = remember(laid) { { laid.value } }
                RowFigure(posts, placed, film, { unrolled.value }, playback, playing)
            }
        }
    }
}

@Composable
private fun nextFriendNamed(row: PostRowState, friend: TileSite): State<Float> {
    val onLast by remember(row, friend) { derivedStateOf { !row.scrubs(friend) && (row.shares(friend).lastOrNull() ?: 0f) >= ARRIVED } }
    return animateFloatAsState(if (onLast) 1f else 0f, Motion.panel(Motion.RestFraction))
}

private fun List<SeriesItem>.widths(photo: Float, film: () -> Float) = { at: Int -> if (getOrNull(at)?.hasFilm == true) film() else photo }

private data class PanelShape(val span: RowSpan?) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val panel = span?.let { Rect(it.left, 0f, it.right, size.height) } ?: Rect.Zero
        return Outline.Rounded(RoundRect(panel, CornerRadius(panel.height / 2)))
    }
}

@Composable
private fun Modifier.panel(span: () -> RowSpan?) = graphicsLayer {
    shape = PanelShape(span())
    clip = true
}.background(MaterialTheme.colorScheme.surfaceContainerHigh)

private fun List<SeriesItem>.needFigure() = size > 1 || any { it.hasFilm }

private data class RowFit(val film: Float, val room: RowRoom)

private fun Density.rowFit(posts: List<SeriesItem>, width: Float, sizes: PreviewSizes, pills: PillSizes?): RowFit {
    val pad = PreviewInset.toPx()
    val named = RowRoom(width, pad, pills?.run { RowPills(closed, readable, gap) }, named = 1f)
    val film = sizes.filmIn(named, posts.size, FilmStripSize.width.toPx())
    val last = if (posts.last().hasFilm) film else sizes.wide
    return RowFit(film, RowRoom(width, pad, pills?.beside(width, pad, last)))
}

private fun Modifier.steps(row: PostRowState, friend: TileSite, count: Int, pick: (Int) -> Unit) = testTag(VIEWER_DOTS).semantics {
    val near = row.near(friend)
    stateDescription = "${near + 1} / $count"
    progressBarRangeInfo = ProgressBarRangeInfo(near.toFloat(), 0f..(count - 1).toFloat(), count - 2)
    setProgress { value ->
        pick(value.roundToInt())
        true
    }
}

@Composable
private fun Modifier.scrubs(row: PostRowState, friend: TileSite, sizes: PreviewSizes, room: () -> RowRoom, cells: () -> List<PreviewCell>): Modifier {
    val haptics = rememberHaptics()
    LaunchedEffect(row, friend, haptics) {
        snapshotFlow { row.scrubs(friend) }.collectLatest { scrubs ->
            if (scrubs) snapshotFlow { row.near(friend) }.drop(1).collect { haptics.play(Haptic.SCRUB_STEP) }
        }
    }
    return draggable(
        rememberDraggableState(row::drag),
        Orientation.Horizontal,
        enabled = LocalStageReach.current,
        onDragStarted = { from -> cells().takeIf { it.isNotEmpty() }?.let { row.grab(friend, RowScrub.on(it, from.x, room(), sizes)) } },
        onDragStopped = { row.release(cells(), room()) },
    )
}

@Composable
private fun Preview(item: SeriesItem, unrolled: () -> Float, onClick: () -> Unit, cell: () -> PreviewCell?) {
    val side = with(LocalDensity.current) { WidePreview.roundToPx() }
    val top = with(LocalDensity.current) { (PreviewInset - CookieOver).toPx() }
    val opened = { if (item.hasFilm) unrolled() else 0f }
    val weight = { cell()?.weight ?: 0f }
    val cut = Modifier.graphicsLayer {
        alpha = lerp(PREVIEW_DIMMED, 1f, weight())
        shape = CookieCut(weight() * (1f - opened()), CornerSize(PreviewCorner), inset = CookieOver)
        clip = true
    }
    Box(
        Modifier.standingAt { cell()?.let { Rect(it.left, top, it.right, top + side) } ?: Rect.Zero }
            .then(cut)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clearAndSetSemantics {}
            .focusProperties { canFocus = false }
            .pressable(enabled = LocalStageReach.current, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.requiredSize(WidePreview), contentAlignment = Alignment.Center) {
            SeriesStill(item, cropped = true, side, Modifier.fillMaxSize(), live = false, alignment = Heads)
            if (item is SeriesItem.Reel) Film(item) { weight() * unrolled() }
        }
    }
    if (item is SeriesItem.Reel) VideoMark(cell)
}

@Composable
private fun VideoMark(cell: () -> PreviewCell?) {
    val colors = MaterialTheme.colorScheme
    val (radius, inset, foot) = with(LocalDensity.current) { Triple(VideoBadge.toPx() / 2, VideoBadgeInset.toPx(), (PreviewInset + PreviewHeight).toPx()) }
    Box(
        Modifier.standingAt { cell()?.let { Rect(Offset(it.right - inset, foot - inset), radius) } ?: Rect.Zero }
            .graphicsLayer { alpha = 1f - (cell()?.weight ?: 1f) }
            .background(colors.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Symbol("play_arrow", size = VideoBadgeGlyph, tint = colors.onPrimary) }
}
