@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.fresence.protocol.DefaultAnimationLimit
import kotlinx.coroutines.delay
import kotlin.time.Duration

val LocalAnimationLimit = compositionLocalOf<Duration?> { DefaultAnimationLimit }

@Composable
fun withinAnimationLimit(runs: Boolean): Boolean {
    val limit = LocalAnimationLimit.current
    var spent by remember(runs, limit) { mutableStateOf(false) }
    LaunchedAfter(limit.takeIf { runs }, runs) { spent = true }
    return runs && !spent
}

/** [then] runs once [wait] has passed since the last change of it or of [keys]; a null [wait] waits for nothing. */
@Composable
@NonRestartableComposable
internal fun LaunchedAfter(wait: Duration?, vararg keys: Any?, then: () -> Unit) {
    val latest by rememberUpdatedState(then)
    LaunchedEffect(wait, *keys) {
        if (wait == null) return@LaunchedEffect
        delay(wait)
        latest()
    }
}
