package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.uikit.captureToImage
import kotlin.math.ceil
import kotlin.math.roundToInt

internal val ScreenBackdrop = Color(0xFF131313)
internal val ScreenCorner = 24.dp
private val HeaderShadeHeight = 96.dp
private val HeaderShade = listOf(0f to 0.6f, 0.55f to 0.5f, 1f to 0f)
private const val SHADE_FROM = 0.9f
private const val CHROME_FROM = 0.75f
private const val SHADE_PULLED_OFF = 600f

// A thumb at `bounds` that hosts the viewer the way a pill or a post thumb does: rememberMediaViewing, Registers, mediaSlot, ThumbPicture.
@Suppress("ktlint:compose:modifier-missing-check")
@Composable
fun HostedViewer(
    series: TileSeries,
    start: Int,
    bounds: Rect,
    onFullscreen: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onClosing: (SeriesItem) -> Unit = {},
    shape: SlotShape = SlotShape.rounded(RoundedTileRadius),
) {
    val density = LocalDensity.current
    val size = remember(bounds) { with(density) { DpSize(bounds.width.toDp(), bounds.height.toDp()) } }
    val viewing = rememberMediaViewing(series, series.items[start].id, size, onDismiss, onFullscreen, onClosing) ?: return
    val drawn = LocalDrawnAlpha.current
    viewing.Registers()
    Box(
        Modifier
            .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            .size(size)
            .graphicsLayer { alpha = drawn() }
            .mediaSlot(viewing.slot, shape),
    ) {
        viewing.ThumbPicture(viewing.current.id)
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.stageOffersPlay(): Boolean = onAllNodes(StageOfferingPlay, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

private val StageOfferingPlay = SemanticsMatcher("the stage offers to play its clip") {
    it.config.getOrNull(SemanticsActions.OnClick)?.label == "Play"
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.capturedWithoutStrip(): PixelMap = onRoot().captureToImage().toPixelMap().without(viewerStrip())

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.viewerStrip(): Rect? = placed(VIEWER_DOTS) ?: placed(VIEWER_METER)

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.capturedWithoutControls(): PixelMap = capturedWithoutStrip().without(placed(VIEWER_CLIP_EDGE))

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.placed(tag: String): Rect? = onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull { it.layoutInfo.isPlaced }?.boundsInRoot

/** The frame as it was before the header's black shade was drawn over it at [share], from the top of the window down. */
internal fun PixelMap.withoutHeaderShade(share: Float, density: Float): PixelMap {
    val height = HeaderShadeHeight.value * density
    for (y in 0 until minOf(this.height, ceil(height).toInt())) {
        val kept = 1f - share * headerShadeAt((y + 0.5f) / height)
        for (x in 0 until width) {
            val shaded = this[x, y]
            fun lit(channel: Float) = (channel / kept).coerceAtMost(1f)
            buffer[bufferOffset + y * stride + x] = Color(lit(shaded.red), lit(shaded.green), lit(shaded.blue)).toArgb()
        }
    }
    return this
}

private fun headerShadeAt(way: Float): Float {
    val (from, to) = HeaderShade.zipWithNext().firstOrNull { (_, to) -> way <= to.first } ?: return 0f
    return lerp(from.second, to.second, (way - from.first) / (to.first - from.first))
}

/** The header shade lives in the last tenth of the backdrop, which a pull down fades too, and arrives with the chrome of the flight. */
internal val MediaScreen.headerShade: Float
    get() {
        val flight = shown?.flight ?: return 0f
        val backdrop = (1f - (flight.pulledAway / SHADE_PULLED_OFF).coerceIn(0f, 1f)) * flight.p
        return shareFrom(SHADE_FROM, backdrop) * shareFrom(CHROME_FROM, flight.p)
    }

private fun shareFrom(start: Float, way: Float) = ((way - start) / (1f - start)).coerceIn(0f, 1f)

internal fun PixelMap.without(part: Rect?): PixelMap {
    val hidden = part?.roundToIntRect()?.intersect(IntRect(0, 0, width, height))?.takeUnless { it.isEmpty } ?: return this
    for (y in hidden.top until hidden.bottom) {
        val row = bufferOffset + y * stride
        buffer.fill(Color.Black.toArgb(), row + hidden.left, row + hidden.right)
    }
    return this
}
