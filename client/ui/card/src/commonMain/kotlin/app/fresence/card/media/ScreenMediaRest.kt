package app.fresence.card.media

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.fresence.uikit.safeDrawingWithoutKeyboard
import kotlin.math.roundToInt

internal val ScreenHeaderBottom = 72.dp
internal val ScreenRowHeight = 64.dp
internal val ScreenRowBottom = 16.dp
internal val MediaOverRow = 4.dp

/** Where a photo or a clip rests on the phone screen, whose row of previews starts at [floor]. */
internal data class ScreenMediaRest(private val room: Int, private val safeTop: Int, private val header: Int, private val floor: Int) {
    fun band(height: Int): MediaBand = mediaBand(height, safeTop, header, floor)

    fun shift(height: Int): Int = band(height).top - (room - height) / 2

    fun across(width: Int, height: Int): Int = if (height == 0) width else (width * (band(height).height.toFloat() / height)).roundToInt()

    fun belowMedia(height: Int): Int = band(height).let { floor - it.top - it.height }

    fun liesUnderHeader(width: Float, aspect: Float): Boolean = band((width / aspect).roundToInt()).top < safeTop + header
}

internal data class MediaBand(val top: Int, val height: Int)

internal fun mediaBand(height: Int, safeTop: Int, header: Int, floor: Int): MediaBand {
    val under = safeTop + header
    val space = (floor - under).coerceAtLeast(0)
    if (height <= space) return MediaBand(under + (space - height) / 2, height)
    return MediaBand(safeTop, height.coerceAtMost((floor - safeTop).coerceAtLeast(0)))
}

@Composable
internal fun rememberScreenMediaRest(room: Int): ScreenMediaRest {
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawingWithoutKeyboard
    val safeTop = insets.getTop(density)
    val safeBottom = insets.getBottom(density)
    return remember(room, safeTop, safeBottom, density) {
        with(density) {
            val floor = room - safeBottom - (ScreenRowBottom + ScreenRowHeight + MediaOverRow).roundToPx()
            ScreenMediaRest(room, safeTop, ScreenHeaderBottom.roundToPx(), floor)
        }
    }
}

// Reports the size it was given: the parent centres by it, while the flight measures the picture inside.
internal fun Modifier.restsOn(rest: ScreenMediaRest?): Modifier = if (rest == null) {
    this
} else {
    layout { measurable, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val band = rest.band(height)
        val across = rest.across(width, height)
        val placeable = measurable.measure(Constraints.fixed(across, band.height))
        layout(width, height) { placeable.place((width - across) / 2, rest.shift(height)) }
    }
}
