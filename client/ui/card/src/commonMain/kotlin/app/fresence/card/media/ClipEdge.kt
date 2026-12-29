package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
import app.fresence.uikit.theme.OnMedia
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

const val VIEWER_CLIP_EDGE = "viewer_clip_edge"

private val TimeStart = 16.dp
private val SoundEnd = 12.dp
private val EdgeBottom = 12.dp
private val EdgeHeight = 48.dp
private val TimeHalo = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 8f)
private val FootShade = 96.dp
private val FootShadeColors = listOf(Color.Transparent, MediaDim)

@Composable
internal fun ClipEdge(viewer: MediaViewerState, opening: TileOpening, seen: () -> Float) {
    val playback = opening.series ?: return
    val reel = opening.meteredReel ?: return
    val window = LocalMediaScreen.current?.window ?: return
    val rest = rememberScreenMediaRest(window.height.roundToInt())
    val aspect = viewer.media?.takeIf { it.itemId == reel.id }?.aspect ?: reel.aspect()
    val height = (aspect?.let { window.width / it } ?: window.height).roundToInt()
    val side = with(LocalDensity.current) { ((window.width - rest.across(window.width.roundToInt(), height)) / 2).coerceAtLeast(0f).toDp() }
    Box(Modifier.fillMaxWidth().standsOver { rest.belowMedia(height) + MediaOverRow.roundToPx() }) {
        Row(
            Modifier.crossesOver(seen).arrivesOnItsPage(opening, playback).fillMaxWidth().heightIn(min = FootShade)
                .shadesFoot(side).wrapContentHeight(Alignment.Bottom).testTag(VIEWER_CLIP_EDGE)
                .padding(start = side + TimeStart, end = side + SoundEnd, bottom = EdgeBottom).heightIn(min = EdgeHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).hiddenWhile(playback.gripped)) { ClipTime(playback) }
            if (playback.hasSound) SoundToggle(playback, ButtonGround.SCREEN)
        }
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

@Composable
private fun ClipTime(playback: SeriesPlayback) {
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    Text(
        playedOf(seconds, playback.length),
        color = OnMedia,
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum", shadow = TimeHalo),
        maxLines = 1,
    )
}

internal val SeriesPlayback.playedSeconds: Long get() = position.coerceIn(Duration.ZERO, length.coerceAtLeast(Duration.ZERO)).inWholeSeconds

internal fun playedOf(seconds: Long, length: Duration): String = "${playClock(seconds.seconds)} / ${playClock(length)}"

private fun Modifier.standsOver(lift: Density.() -> Int) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(placeable.width, 0) { placeable.place(0, -placeable.height - lift()) }
}
