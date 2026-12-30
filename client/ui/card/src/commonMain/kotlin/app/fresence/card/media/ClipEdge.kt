package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.theme.MediaDim
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

const val VIEWER_CLIP_EDGE = "viewer_clip_edge"

private val SoundEnd = 12.dp
private val EdgeBottom = 12.dp
private val EdgeHeight = 48.dp
private val FootShade = 96.dp
private val FootShadeColors = listOf(Color.Transparent, MediaDim)

@Composable
internal fun ClipEdge(viewer: MediaViewerState, opening: TileOpening, friendAway: () -> Float) {
    val playback = opening.series ?: return
    val reel = opening.meteredReel?.takeIf { playback.hasSound } ?: return
    val window = LocalMediaScreen.current?.window ?: return
    val rest = rememberScreenMediaRest(window.height.roundToInt())
    val aspect = viewer.media?.takeIf { it.itemId == reel.id }?.aspect ?: reel.aspect()
    val height = (aspect?.let { window.width / it } ?: window.height).roundToInt()
    val side = with(LocalDensity.current) { ((window.width - rest.across(window.width.roundToInt(), height)) / 2).coerceAtLeast(0f).toDp() }
    Box(Modifier.fillMaxWidth().standsOver { rest.belowMedia(height) + MediaOverRow.roundToPx() }) {
        val pager = viewer.screenPager
        val onItsPage = Modifier.graphicsLayer {
            if (pager == null) return@graphicsLayer
            val fades = viewer.stack.fading
            alpha = if (fades) pager.shareOf(opening, playback.id) else 1f
            translationX = if (fades) 0f else (pager.pagesAway(opening, playback.id)?.minus(friendAway()) ?: 0f) * pager.restPitch
        }
        Box(
            onItsPage.fillMaxWidth().heightIn(min = FootShade)
                .testTag(VIEWER_CLIP_EDGE).shadesFoot(side).wrapContentHeight(Alignment.Bottom)
                .padding(end = side + SoundEnd, bottom = EdgeBottom).heightIn(min = EdgeHeight),
            contentAlignment = Alignment.CenterEnd,
        ) { SoundToggle(playback, ButtonGround.SCREEN) }
    }
}

private fun Modifier.shadesFoot(side: Dp) = drawBehind {
    val inset = side.toPx()
    drawRoundRect(
        Brush.verticalGradient(FootShadeColors),
        topLeft = Offset(inset, 0f),
        size = Size(size.width - 2 * inset, size.height),
        cornerRadius = CornerRadius(ScreenMediaCorner.toPx()),
    )
}

internal val SeriesPlayback.playedSeconds: Long get() = position.coerceIn(Duration.ZERO, length.coerceAtLeast(Duration.ZERO)).inWholeSeconds

internal fun playedOf(seconds: Long, length: Duration): String = "${playClock(seconds.seconds)} / ${playClock(length)}"

private fun Modifier.standsOver(lift: Density.() -> Int) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height - lift()) }
}
