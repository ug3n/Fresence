package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.unit.IntOffset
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
import app.fresence.uikit.theme.OnMedia
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt

private val SlimPreview = 44.dp
private val WidePreview = 68.dp
private val PreviewGap = 4.dp
private val PreviewShape = RoundedCornerShape(16.dp)
private val PreviewRing = 3.dp
private val PreviewGlyph = 24.dp
internal val FadesBelow = 10.dp
private val Heads = BiasAlignment(0f, -0.6f)

@Composable
internal fun PostPreviews(viewer: MediaViewerState, friend: TileSite, opening: TileOpening, modifier: Modifier = Modifier) {
    val posts = viewer.postsOf(friend)
    val alone = posts.size < 2
    val beside = viewer.friendsBeside(friend) != null
    val figured = posts.needFigure()
    if (posts.isEmpty() || !figured && !beside) return
    val density = LocalDensity.current
    val sizes = remember(density) { with(density) { PreviewSizes(SlimPreview.toPx(), WidePreview.toPx(), PreviewGap.toPx()) } }
    val unrolled = animateFloatAsState(if (viewer.row.scrubs(friend)) 0f else 1f, Motion.panel(Motion.RestFraction))
    BoxWithConstraints(modifier.height(ScreenRowHeight)) {
        val width = constraints.maxWidth.toFloat()
        val (film, room) = density.rowFit(posts, width, sizes, if (beside) density.pillSizes() else null)
        val laid = remember(viewer, friend, room, sizes, film) {
            derivedStateOf {
                val shown = viewer.postsOf(friend)
                val opened = { at: Int -> if (shown.getOrNull(at)?.hasFilm == true) lerp(sizes.wide, film, unrolled.value) else sizes.wide }
                laidCells(viewer.row.shares(friend), sizes, opened) { viewer.row.startOf(friend, it, room) }
            }
        }
        val cells = remember(laid) { derivedStateOf { laid.value.onScreen(width) } }
        val onScreen by remember(cells) { derivedStateOf { cells.value.map { it.at } } }
        val pick = { at: Int -> viewer.row.pick(friend, at, laid.value, room) }
        val touches = if (alone) Modifier else Modifier.steps(viewer.row, friend, posts.size, pick).scrubs(viewer.row, friend, sizes, room) { laid.value }
        Box(Modifier.fillMaxSize().then(touches)) {
            onScreen.forEach { at ->
                val item = posts.getOrNull(at) ?: return@forEach
                key(item.id) {
                    Preview(item, width, { unrolled.value }, onClick = { pick(at) }) { cells.value.firstOrNull { it.at == at } }
                }
            }
            val playback = opening.series
            val playing = posts.indexOfFirst { it.id == opening.meteredReel?.id }
            if (playback != null && playing >= 0) {
                key(playback) {
                    val cell = { cells.value.firstOrNull { it.at == playing } }
                    FilmSeek(playback, width, { (cell()?.weight ?: 0f) * unrolled.value }, cell)
                }
            }
            val placed = remember(laid) { { laid.value } }
            FriendPills(viewer, friend, room, placed)
            if (figured) RowFigure(posts, placed, { unrolled.value }, playback, playing)
        }
    }
}

private fun List<SeriesItem>.needFigure() = size > 1 || any { it.hasFilm }

private data class RowFit(val film: Float, val room: RowRoom)

private fun Density.rowFit(posts: List<SeriesItem>, width: Float, sizes: PreviewSizes, pills: PillSizes?): RowFit {
    val taken = if (posts.size < 2 && pills != null) 2 * (pills.closed + pills.gap) else 0f
    val film = FilmStripSize.width.toPx().coerceAtMost(width - taken)
    val last = if (posts.last().hasFilm) film else sizes.wide
    return RowFit(film, RowRoom(width, pills?.beside(width, posts.size, last)))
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
private fun Modifier.scrubs(row: PostRowState, friend: TileSite, sizes: PreviewSizes, room: RowRoom, cells: () -> List<PreviewCell>): Modifier {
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
        onDragStarted = { from -> cells().takeIf { it.isNotEmpty() }?.let { row.grab(friend, RowScrub.on(it, from.x, room, sizes)) } },
        onDragStopped = { row.release(cells(), room) },
    )
}

@Composable
private fun Preview(item: SeriesItem, room: Float, unrolled: () -> Float, onClick: () -> Unit, cell: () -> PreviewCell?) {
    val side = with(LocalDensity.current) { WidePreview.roundToPx() }
    val height = with(LocalDensity.current) { ScreenRowHeight.toPx() }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.standingAt { cell()?.squeezed(room)?.let { Rect(it.left, 0f, it.right, height) } ?: Rect.Zero }
            .graphicsLayer { alpha = (size.width / FadesBelow.toPx()).coerceAtMost(1f) }
            .clip(PreviewShape)
            .background(colors.surfaceContainerHighest)
            .clearAndSetSemantics {}
            .focusProperties { canFocus = false }
            .pressable(enabled = LocalStageReach.current, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.offset { IntOffset(cell()?.let { it.centre - it.squeezed(room).centre }?.roundToInt() ?: 0, 0) }
                .requiredSize(WidePreview, ScreenRowHeight),
            contentAlignment = Alignment.Center,
        ) {
            SeriesStill(item, cropped = true, side, Modifier.fillMaxSize(), live = false, alignment = Heads)
            if (item is SeriesItem.Reel) {
                Film(item) { (cell()?.weight ?: 0f) * unrolled() }
                Box(Modifier.graphicsLayer { alpha = 1f - (cell()?.weight ?: 0f) }) { Symbol("play_arrow", size = PreviewGlyph, tint = OnMedia) }
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = cell()?.weight ?: 0f }.border(PreviewRing, colors.primary, PreviewShape)) {}
    }
}
