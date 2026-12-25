package app.fresence.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal const val DEFAULT_ZOOM = 1f
private val ZOOM_STEPS = listOf(0.67f, 0.75f, 0.8f, 0.9f, DEFAULT_ZOOM, 1.1f, 1.25f, 1.5f, 1.75f, 2f)

private val ZOOM_LABEL_SHOWN = 1.5.seconds
private val ZoomLabelPadding = 8.dp
private val ZoomLabelInset = 16.dp

internal fun Float.asZoom(): Float = coerceIn(ZOOM_STEPS.first(), ZOOM_STEPS.last())

internal fun zoomAfter(event: KeyEvent, zoom: Float): Float? {
    if (event.type != KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed)) return null
    return zoomAfter(event.key, zoom)
}

internal fun zoomAfter(key: Key, zoom: Float): Float? = when (key) {
    Key.Equals, Key.Plus, Key.NumPadAdd -> ZOOM_STEPS.firstOrNull { it > zoom } ?: zoom
    Key.Minus, Key.NumPadSubtract -> ZOOM_STEPS.lastOrNull { it < zoom } ?: zoom
    Key.Zero, Key.NumPad0 -> DEFAULT_ZOOM
    else -> null
}

@Composable
internal fun Zoomed(zoom: Float, content: @Composable () -> Unit) {
    val system = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(system.density * zoom, system.fontScale), content = content)
}

internal fun zoomLabel(zoom: Float) = "${(zoom * 100).roundToInt()}%"

@Composable
internal fun ZoomIndicator(zoom: Float, presses: Int, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(presses) {
        if (presses == 0) return@LaunchedEffect
        shown = true
        delay(ZOOM_LABEL_SHOWN)
        shown = false
    }
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(shown, modifier.padding(ZoomLabelInset), enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.slowEffectsSpec())) {
        val colors = MaterialTheme.colorScheme
        Text(
            zoomLabel(zoom),
            Modifier.clip(CircleShape).background(colors.inverseSurface).padding(horizontal = ZoomLabelInset, vertical = ZoomLabelPadding),
            color = colors.inverseOnSurface,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}
