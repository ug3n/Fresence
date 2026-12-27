@file:Suppress("ktlint:compose:lambda-param-in-effect")

package app.fresence.card.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.fresence.uikit.snapshot.snapshotFlow

internal class RunCounter(private val onRunning: (Boolean) -> Unit) {
    private var users = 0

    fun acquire() {
        if (users++ == 0) onRunning(true)
    }

    fun release() {
        check(users > 0) { "run_counter_released_without_acquire" }
        if (--users == 0) onRunning(false)
    }
}

internal interface RunGated {
    val runners: RunCounter
}

internal interface Playback {
    val isRunning: Boolean

    fun start()

    fun stop()
}

// A started drawable must be seen running by the recording of the display list, so start waits for
// the next draw; the snapshot read in beforeDraw makes the painter redraw when the flag flips.
internal class DrawStartedPlayback(private val playback: Playback) : RunGated {
    private var wanted by mutableStateOf(false)

    override val runners = RunCounter { running ->
        wanted = running
        if (!running) playback.stop()
    }

    fun beforeDraw() {
        if (wanted && !playback.isRunning) playback.start()
    }
}

@Composable
internal fun rememberRunning(gate: RunGated?, allowed: Boolean, onScreen: () -> Boolean): Boolean {
    val scrolling = LocalLivePaused.current
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(gate, allowed, scrolling) {
        var held = false
        try {
            snapshotFlow { allowed && onScreen() && !scrolling() }.collect { runs ->
                running = runs
                if (gate == null || runs == held) return@collect
                held = runs
                if (runs) gate.runners.acquire() else gate.runners.release()
            }
        } finally {
            if (held) gate?.runners?.release()
        }
    }
    return running
}
