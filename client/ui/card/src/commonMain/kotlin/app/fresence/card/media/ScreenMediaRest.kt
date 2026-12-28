package app.fresence.card.media

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.fresence.uikit.safeDrawingWithoutKeyboard

internal val ScreenHeaderBottom = 72.dp

/** Where a photo or a clip rests on the phone screen: centred, or from the status bar down when the header would lie over it. */
internal class ScreenMediaRest(private val room: Int, private val safeTop: Int, private val header: Int) {
    fun top(height: Int): Int {
        val centred = (room - height) / 2
        return if (centred >= safeTop + header) centred else minOf(safeTop, room - height)
    }

    fun shift(height: Int): Int = top(height) - (room - height) / 2
}

@Composable
internal fun rememberScreenMediaRest(room: Int): ScreenMediaRest {
    val density = LocalDensity.current
    val safeTop = WindowInsets.safeDrawingWithoutKeyboard.getTop(density)
    return remember(room, safeTop, density) { ScreenMediaRest(room, safeTop, with(density) { ScreenHeaderBottom.roundToPx() }) }
}

internal fun Modifier.restsOn(rest: ScreenMediaRest?): Modifier = if (rest == null) {
    this
} else {
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) { placeable.place(0, rest.shift(placeable.height)) }
    }
}
