package app.fresence.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.uikit.FilledTonalIconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.buttonHalo
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private val HoldDelay = 400.milliseconds
private val RepeatStart = 160.milliseconds
private val RepeatFloor = 35.milliseconds
private const val REPEAT_SPEEDUP = 0.88

// A tap steps once, holding repeats faster and faster; the tap that ends a hold is not a step.
@Composable
internal fun StepButton(
    icon: String,
    label: String,
    enabled: Boolean,
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
    shapes: IconButtonShapes = IconButtonDefaults.shapes(),
    iconSize: Dp = 20.dp,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val step by rememberUpdatedState(onStep)
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, enabled) {
        if (!pressed || !enabled) return@LaunchedEffect
        held = false
        delay(HoldDelay)
        held = true
        var wait = RepeatStart
        while (true) {
            step()
            delay(wait)
            wait = (wait * REPEAT_SPEEDUP).coerceAtLeast(RepeatFloor)
        }
    }
    Tooltip(label) {
        FilledTonalIconButton(
            onClick = { if (!held) step() },
            modifier = modifier.buttonHalo(source, enabled),
            enabled = enabled,
            shapes = shapes,
            interactionSource = source,
        ) {
            Symbol(icon, size = iconSize, contentDescription = label)
        }
    }
}
