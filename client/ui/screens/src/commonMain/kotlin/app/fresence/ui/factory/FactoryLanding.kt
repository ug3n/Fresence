package app.fresence.ui.factory

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import app.fresence.uikit.theme.Motion

private const val LANDS_FROM = 0.7f

/** The centre of the figure the first version comes out of, in the root; null while none is on the page. */
internal class Landing {
    var center: Offset? = null
    var side = 0f

    /** The top left corner of the plate a card stands on, in the root. */
    var plate: Offset? = null
    var last: FactoryPage? = null
}

internal val LayoutCoordinates.centerInRoot: Offset get() = localToRoot(size.toSize().center)

internal fun Modifier.takesOffFrom(landing: Landing, waits: Boolean): Modifier = onPlaced {
    landing.center = if (waits) it.centerInRoot else null
    landing.side = it.size.width * FIGURE_SHARE
}

@Composable
internal fun Modifier.landsFrom(landing: Landing): Modifier {
    val from = remember { landing.center } ?: return this
    val arrived = remember { Animatable(0f) }
    var place by remember { mutableStateOf(from) }
    LaunchedEffect(Unit) { arrived.animateTo(1f, Motion.settle) }
    return onPlaced { place = it.centerInRoot }.graphicsLayer {
        val left = 1f - arrived.value
        translationX = (from.x - place.x) * left
        translationY = (from.y - place.y) * left
        scaleX = lerp(LANDS_FROM, 1f, arrived.value)
        scaleY = scaleX
    }
}
