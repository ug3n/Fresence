package app.fresence.card.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.media.ViewerPhase
import app.fresence.uikit.awaitDrawn
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.flow.collectLatest

internal enum class ChromePart { HEADER, CONTROLS, FLOOR }

// The chrome is out of sight for most of a flight and a friend beside the shown one until a swipe, so both are composed
// and dropped there one piece per frame instead of in the frame that starts or ends a move.
@Stable
internal class ChromeMount(private val viewer: MediaViewerState) {
    private var mounted by mutableIntStateOf(0)
    private val visible by derivedStateOf { chromeWindow(viewer.flight.p) > 0f }

    var ready by mutableStateOf(emptyList<TileSite>())
        private set

    fun has(part: ChromePart): Boolean = part.ordinal < mounted || visible

    suspend fun run() = snapshotFlow(::stage).collectLatest { stage ->
        when (stage) {
            Stage.Leaving -> {
                becomesReady(emptyList())
                while (mounted > 0) {
                    awaitDrawn()
                    mounted--
                }
            }
            Stage.Moving -> mountsAll()
            is Stage.Resting -> {
                mountsAll()
                becomesReady(stage.friends)
            }
        }
    }

    fun clear() {
        mounted = 0
        ready = emptyList()
    }

    private fun stage(): Stage {
        if (viewer.phase is ViewerPhase.Closing && !visible) return Stage.Leaving
        return if (viewer.moving) Stage.Moving else Stage.Resting(viewer.shownAndBeside())
    }

    private suspend fun mountsAll() {
        while (mounted < ChromePart.entries.size) {
            awaitDrawn()
            mounted++
        }
    }

    private suspend fun becomesReady(friends: List<TileSite>) {
        (ready - friends.toSet()).forEach {
            awaitDrawn()
            ready -= it
        }
        (friends - ready.toSet()).forEach {
            awaitDrawn()
            ready += it
        }
    }

    private sealed interface Stage {
        data object Leaving : Stage

        data object Moving : Stage

        data class Resting(val friends: List<TileSite>) : Stage
    }
}

@Composable
internal fun RunsChromeMount(viewer: MediaViewerState) {
    LaunchedEffect(viewer) { viewer.chrome.run() }
    DisposableEffect(viewer) { onDispose { viewer.chrome.clear() } }
}
