package app.fresence.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.currentComposer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import app.fresence.desktop.os.osCapabilities
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlin.time.Duration.Companion.seconds

internal const val MAIN_WINDOW_TITLE = "Fresence"

internal class WindowPresence(window: AppWindowState, scope: CoroutineScope, workspaceShown: (onScreen: Flow<Boolean>) -> Flow<Boolean>) {
    val seen: StateFlow<Boolean> = snapshotFlow { window.onScreen }.distinctUntilChanged().let { onScreen ->
        combine(onScreen, workspaceShown(onScreen)) { screen, workspace -> screen && workspace }
    }.stateIn(scope, SharingStarted.Eagerly, false)

    companion object {
        private val own = OwnWindow(WM_CLASS, MAIN_WINDOW_TITLE)

        fun of(window: AppWindowState, scope: CoroutineScope): WindowPresence = WindowPresence(window, scope) { onScreen ->
            osCapabilities.windowWatch()?.shown(own, onScreen) ?: flowOf(true)
        }
    }
}

internal data class OwnWindow(val wmClass: String, val title: String)

// A keyed AnimatedContent paused halfway recomposes on every frame, so transitions end before the clock stops.
// A hidden window gets about one frame a second and a transition needs two or three.
private val TransitionsEnd = 3.seconds

// Belongs at the root of a window's content: only the root composition has the window's recomposer as its parent.
@Composable
internal fun WhileSeen(seen: Boolean, content: @Composable () -> Unit) {
    val recomposer = WindowRecomposer.of(currentComposer.composition)
    LaunchedEffect(recomposer, seen) {
        if (!seen) {
            delay(TransitionsEnd)
            recomposer.pauseCompositionFrameClock()
            try {
                awaitCancellation()
            } finally {
                recomposer.resumeCompositionFrameClock()
            }
        }
    }
    CompositionLocalProvider(
        LocalLifecycleOwner provides rememberLifecycleOwner(maxLifecycle = if (seen) Lifecycle.State.RESUMED else Lifecycle.State.CREATED),
        content = content,
    )
}
