package app.fresence.ui.app

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.blockTouches
import app.fresence.uikit.theme.FresenceTheme
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.withContext

private const val BURST_QUIET_MS = 500

// The quiet is a wait, not motion: it keeps its length when the system turns animations off.
private object UnscaledTime : MotionDurationScale {
    override val scaleFactor = 1f
}

typealias DemoPicker = @Composable (onClose: () -> Unit) -> Unit

@Composable
fun DemoSwitch(dynamicColors: DynamicColors?, picker: DemoPicker?, content: @Composable (onDemo: (() -> Unit)?) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    if (picking && picker != null) {
        FresenceTheme(dynamicColors) { IgnoreTapBurstTail { picker { picking = false } } }
    } else {
        content(picker?.let { { picking = true } })
    }
}

@Composable
private fun IgnoreTapBurstTail(content: @Composable () -> Unit) {
    var presses by remember { mutableIntStateOf(0) }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(presses) {
        withContext(UnscaledTime) { animate(0f, 1f, animationSpec = Motion.constantPace(BURST_QUIET_MS)) { _, _ -> } }
        settled = true
    }
    Box(propagateMinConstraints = true) {
        content()
        if (!settled) Box(Modifier.matchParentSize().blockTouches { presses++ })
    }
}
