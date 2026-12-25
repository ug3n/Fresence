package app.fresence.ui.layer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private class Last<T>(var value: T)

@Composable
fun <T> lastWhile(value: T, keep: Boolean): T {
    val last = remember { Last(value) }
    if (keep) last.value = value
    return last.value
}
