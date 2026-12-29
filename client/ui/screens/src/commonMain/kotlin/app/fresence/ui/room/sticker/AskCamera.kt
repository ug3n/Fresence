package app.fresence.ui.room.sticker

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

internal enum class AskStage { CLOSED, OPENING, FRAMING, SHOOTING }

private enum class AskPress { SHUTTER, FLIP }

@Stable
internal class AskCamera(private val taker: ShotTaker, private val keep: suspend (TakenShot) -> Unit) {
    var stage by mutableStateOf(AskStage.CLOSED)
        private set
    var refused by mutableStateOf(false)
        private set
    val covered: Boolean get() = !taker.ready
    val canShoot: Boolean get() = stage == AskStage.FRAMING && taker.ready

    // Without a buffer a press is taken only while the flow waits for one, so the second tap of a pair is lost.
    private val presses = Channel<AskPress>(Channel.RENDEZVOUS)
    private var filming: Job? = null

    fun open(scope: CoroutineScope) {
        if (filming != null) return
        stage = AskStage.OPENING
        refused = false
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (taker.open()) film() else refused = true
            } finally {
                if (filming === coroutineContext.job) close()
            }
        }
        filming = job
        job.start()
    }

    fun shoot() {
        if (canShoot) presses.trySend(AskPress.SHUTTER)
    }

    fun flip() {
        if (canShoot) presses.trySend(AskPress.FLIP)
    }

    fun leave() {
        filming?.cancel()
        close()
    }

    private fun close() {
        filming = null
        stage = AskStage.CLOSED
    }

    private suspend fun film() {
        while (true) {
            stage = AskStage.FRAMING
            when (presses.receive()) {
                AskPress.SHUTTER -> {
                    stage = AskStage.SHOOTING
                    taker.take()?.let { return keep(it) }
                }
                AskPress.FLIP -> taker.turnAround()
            }
        }
    }
}
