package app.fresence.ui.factory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.sceneColor
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_tone_own
import app.fresence.uikit.Haptic
import app.fresence.uikit.rememberHaptics
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private const val LAST_DEGREE = 359
private const val WEDGES = 8
private const val STOPS = 24
private const val TICK_DEGREES = 15

@Composable
private fun rememberHues(count: Int): List<Color> {
    val colors = MaterialTheme.colorScheme
    return remember(colors, count) { List(count) { sceneColor("hue${LAST_DEGREE * it / count}", colors) } }
}

@Composable
internal fun HueWheel(modifier: Modifier = Modifier) {
    val hues = rememberHues(WEDGES)
    Canvas(modifier) {
        val turn = 360f / WEDGES
        val reach = Size(size.width * 2, size.height * 2)
        hues.forEachIndexed { index, hue -> drawArc(hue, index * turn - 90f, turn + 0.5f, useCenter = true, Offset(-size.width / 2, -size.height / 2), reach) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HueSlider(degrees: Int, onDegrees: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val hues = rememberHues(STOPS)
    val words = stringResource(Res.string.factory_tone_own)
    val haptics = rememberHaptics()
    Slider(
        value = degrees.toFloat(),
        onValueChange = { raw ->
            val next = raw.roundToInt()
            if (next / TICK_DEGREES != degrees / TICK_DEGREES) haptics.play(Haptic.SCRUB_STEP)
            if (next != degrees) onDegrees(next)
        },
        modifier = modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = words },
        valueRange = 0f..LAST_DEGREE.toFloat(),
        thumb = {
            Box(
                Modifier.width(14.dp).height(56.dp).background(colors.onSurface, CircleShape)
                    .padding(4.dp).background(sceneColor("hue$degrees", colors), CircleShape),
            )
        },
        track = { Box(Modifier.fillMaxWidth().height(40.dp).background(Brush.horizontalGradient(hues), RoundedCornerShape(14.dp))) },
    )
}
