package app.fresence.card.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.fresence.uikit.awaitDrawn

internal enum class ChromePart { HEADER, CONTROLS, FLOOR }

// The chrome fades in only late in the opening flight, so its parts are composed one per frame after the frame that starts the flight.
@Stable
internal class ChromeMount(visible: () -> Boolean) {
    private var mounted by mutableIntStateOf(0)
    private val needed by derivedStateOf(visible)

    fun has(part: ChromePart): Boolean = part.ordinal < mounted || needed

    suspend fun run() {
        while (mounted < ChromePart.entries.size) {
            awaitDrawn()
            mounted++
        }
    }
}

@Composable
internal fun rememberChromeMount(viewer: MediaViewerState): ChromeMount {
    val mount = remember(viewer) { ChromeMount { chromeWindow(viewer.flight.p) > 0f } }
    LaunchedEffect(mount) { mount.run() }
    return mount
}
