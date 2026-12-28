package app.fresence.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.ui.LocalPageContext
import app.fresence.ui.reasonOr
import org.jetbrains.compose.resources.StringResource

@Composable
internal fun SettingsFailure?.reasonOr(summary: String?, what: StringResource): String? = this?.error.reasonOr(summary, what)

@Composable
internal fun LeaveEffect(onLeave: () -> Unit) {
    val current by rememberUpdatedState(onLeave)
    val kept = LocalPageContext.current.kept()
    DisposableEffect(kept) { onDispose { if (!kept) current() } }
}
