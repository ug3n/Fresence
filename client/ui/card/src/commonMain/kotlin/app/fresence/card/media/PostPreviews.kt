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
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia
import kotlin.math.roundToInt

private val SlimPreview = 44.dp
private val WidePreview = 68.dp
private val PreviewGap = 4.dp
private val PreviewShape = RoundedCornerShape(16.dp)
private val PreviewRing = 3.dp
private val PreviewGlyph = 24.dp
private val FadesBelow = 10.dp
private val Heads = BiasAlignment(0f, -0.6f)

@Composable
internal fun PostPreviews(viewer: MediaViewerState, friend: TileSite, opening: TileOpening, modifier: Modifier = Modifier) {
    val posts = viewer.postsOf(friend)
    val alone = posts.size < 2
    if (alone && posts.none { it.hasFilm }) return
    val density = LocalDensity.current
    val sizes = remember(density) { with(density) { PreviewSizes(SlimPreview.toPx(), WidePreview.toPx(), PreviewGap.toPx()) } }
    val unrolled = animateFloatAsState(if (viewer.row.scrubs(friend)) 0f else 1f, Motion.panel(Motion.RestFraction))
    BoxWithConstraints(modifier.height(ScreenRowHeight).then(if (alone) Modifier else Modifier.steps(viewer.row, friend, posts.size))) {
        val room = constraints.maxWidth.toFloat()
        val film = with(density) { FilmStripSize.width.toPx() }.coerceAtMost(room)
        val laid = remember(viewer, friend, room, sizes, film) {
            derivedStateOf {
                val shown = viewer.postsOf(friend)
                laidCells(viewer.row.shares(friend), room, sizes) { at ->
                    if (shown.getOrNull(at)?.hasFilm == true) lerp(sizes.wide, film, unrolled.value) else sizes.wide
                }
            }
        }
        val cells = remember(laid) { derivedStateOf { laid.value.onScreen(room) } }
        val onScreen by remember(cells) { derivedStateOf { cells.value.map { it.at } } }
        Box(Modifier.fillMaxSize().then(if (alone) Modifier else Modifier.scrubs(viewer.row, friend, sizes))) {
            onScreen.forEach { at ->
                val item = posts.getOrNull(at) ?: return@forEach
                key(item.id) {
                    Preview(item, room, { unrolled.value }, onClick = { viewer.row.pick(friend, at) }) { cells.value.firstOrNull { it.at == at } }
                }
            }
            val playback = opening.series
            val playing = posts.indexOfFirst { it.id == opening.meteredReel?.id }
            if (playback != null && playing >= 0) {
                key(playback) {
                    val cell = { cells.value.firstOrNull { it.at == playing } }
                    FilmSeek(playback, room, { (cell()?.weight ?: 0f) * unrolled.value }, cell)
                }
            }
            val placed = remember(laid) { { laid.value } }
            RowFigure(posts, placed, { unrolled.value }, playback, playing)
        }
    }
}

private fun Modifier.steps(row: PostRowState, friend: TileSite, count: Int) = testTag(VIEWER_DOTS).semantics {
    val near = row.near(friend)
    stateDescription = "${near + 1} / $count"
    progressBarRangeInfo = ProgressBarRangeInfo(near.toFloat(), 0f..(count - 1).toFloat(), count - 2)
    setProgress { value ->
        row.pick(friend, value.roundToInt())
        true
    }
}

@Composable
private fun Modifier.scrubs(row: PostRowState, friend: TileSite, sizes: PreviewSizes): Modifier {
    val haptics = rememberHaptics()
    val reachable = LocalStageReach.current
    val dragged = rememberDraggableState { by ->
        val was = row.near(friend)
        row.drag(by, sizes)
        if (row.near(friend) != was) haptics.play(Haptic.SCRUB_STEP)
    }
    return draggable(
        dragged,
        Orientation.Horizontal,
        enabled = reachable,
        onDragStarted = { row.grab(friend) },
        onDragStopped = { row.release() },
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
