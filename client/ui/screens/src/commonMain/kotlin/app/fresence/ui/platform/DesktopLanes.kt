package app.fresence.ui.platform

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal val CardsPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
internal val ListGap = 12.dp
private val LaneMinWidth = 300.dp
internal val DesktopLaneMinWidth = 380.dp
internal const val DESKTOP_MAX_LANES = 6
internal val HomeColumnWidth = 1200.dp

internal fun laneCount(width: Int, minLaneWidth: Int, gap: Int, maxLanes: Int = Int.MAX_VALUE): Int =
    ((width + gap) / (minLaneWidth + gap)).coerceIn(1, maxOf(1, maxLanes))

internal fun laneWidth(width: Int, lanes: Int, gap: Int): Int = (width - gap * (lanes - 1)) / lanes

internal fun homeLanes(width: Dp, layout: LayoutClass): Int = with(Density(1f)) {
    laneCount(cardsWidth(width).roundToPx(), minLaneWidthOf(layout).roundToPx(), ListGap.roundToPx(), maxLanesOf(layout))
}

internal fun homeLaneWidth(width: Dp, layout: LayoutClass): Dp = homeLanes(width, layout).let { lanes -> (cardsWidth(width) - ListGap * (lanes - 1)) / lanes }

internal fun minLaneWidthOf(layout: LayoutClass) = if (layout == LayoutClass.DESKTOP) DesktopLaneMinWidth else LaneMinWidth

internal fun maxLanesOf(layout: LayoutClass) = if (layout == LayoutClass.DESKTOP) DESKTOP_MAX_LANES else Int.MAX_VALUE

private fun cardsWidth(width: Dp) = width - CardsPadding.calculateLeftPadding(LayoutDirection.Ltr) - CardsPadding.calculateRightPadding(LayoutDirection.Ltr)

internal fun desktopLaneWidth(windowWidth: Dp, density: Density): Dp = with(density) {
    val width = cardsWidth(minOf(windowWidth, HomeColumnWidth)).roundToPx()
    val gap = ListGap.roundToPx()
    laneWidth(width, laneCount(width, DesktopLaneMinWidth.roundToPx(), gap, DESKTOP_MAX_LANES), gap).toDp()
}
