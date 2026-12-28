package app.fresence.ui.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import app.fresence.uikit.Notices

@Composable
internal expect fun screenReaderMayBeOn(): Boolean

@Composable
internal fun rememberChromeStays(notices: Notices): () -> Boolean {
    val screenReader by rememberUpdatedState(screenReaderMayBeOn())
    return remember(notices) { { screenReader || notices.shown?.notice?.actionLabel != null } }
}
