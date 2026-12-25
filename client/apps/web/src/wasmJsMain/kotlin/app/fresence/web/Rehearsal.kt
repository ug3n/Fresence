package app.fresence.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlin.time.Duration.Companion.milliseconds

private val PageMove = 500.milliseconds

@Composable
internal fun rememberRehearsal(): Rehearsal? {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return null
    val rehearsal = remember { Rehearsal() }
    DisposableEffect(dispatcher) {
        dispatcher.addInput(rehearsal)
        onDispose { dispatcher.removeInput(rehearsal) }
    }
    return rehearsal
}

/** Opens and closes the heaviest page behind the loader: WebGL compiles a shader, and the browser a wasm function, at the first use. */
internal class Rehearsal : NavigationEventInput() {
    val editCards = MutableSharedFlow<Unit>()

    suspend fun openAndCloseEditor() {
        editCards.subscriptionCount.first { it > 0 }
        editCards.emit(Unit)
        play()
        dispatchOnBackCompleted()
        play()
    }

    private suspend fun play() {
        val end = frame() + PageMove.inWholeNanoseconds
        do {
            val now = frame()
        } while (now < end)
    }
}
