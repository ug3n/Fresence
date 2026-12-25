package app.fresence.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos

@Composable
fun rememberSpread(parts: Int, perFrame: Int = 1): Int = rememberSpreadState(parts, perFrame).value

@Composable
fun rememberSpreadState(parts: Int, perFrame: Int = 1): State<Int> {
    val shown = remember { mutableIntStateOf(0) }
    LaunchedEffect(parts) {
        while (shown.intValue < parts) {
            withFrameNanos {}
            shown.intValue = minOf(parts, shown.intValue + perFrame)
        }
    }
    return shown
}
