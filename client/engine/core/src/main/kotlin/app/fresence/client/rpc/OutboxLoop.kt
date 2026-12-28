package app.fresence.client.rpc

import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.pause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val JITTER = 0.2
private val UNREAD_QUEUE_CAP = 10.seconds

sealed interface SendOutcome {
    // The item is settled or gone from the queue: the next one goes at once.
    data object Done : SendOutcome

    // The item stays queued and its key is paused. A null wait is the loop's backoff on the pace; a given wait is a
    // server-given or fixed one on the wall clock. With reconnectCuts a network signal ends the pause and restarts the
    // backoff. atMost bounds this one wait of the backoff.
    data class Retry(val wait: Duration? = null, val reconnectCuts: Boolean = true, val atMost: Duration = Duration.INFINITE) : SendOutcome
}

// Sends the first item of a queue that is not paused, one at a time. A failure the classifier calls a retry pauses the
// key of its item and the other keys go on; an item is never held by the loop: after the pause next() is asked again, so
// an item sent in doubt stays in the queue for next() to offer. A write that is not a failure of the call is rethrown by
// classify, which the loop logs and pauses like a retry.
class OutboxLoop<T : Any>(
    private val name: String,
    private val log: Logger,
    private val pace: Pace,
    private val reconnect: Reconnect,
    first: Duration,
    cap: Duration,
    private val random: Random = Random.Default,
    private val key: (T) -> Any = { Unit },
    private val next: suspend () -> List<T>,
    private val send: suspend (T) -> Unit,
    private val classify: suspend (T, Exception) -> SendOutcome,
) {
    private class Pause(val cuttable: Boolean, val byBackoff: Boolean)

    private val backoff = Backoff(first, cap, random)
    private val wakes = Channel<Unit>(Channel.CONFLATED)
    private val paused = MutableStateFlow<Map<Any, Pause>>(emptyMap())
    private val retries = MutableStateFlow(0)

    val pausedKeys: StateFlow<Map<Any, Any>> get() = paused

    fun wake() {
        wakes.trySend(Unit)
    }

    fun retryNow() = release { it.cuttable }

    fun serverAccepted() = release { it.byBackoff }

    private fun release(ends: (Pause) -> Boolean) {
        paused.update { held -> held.filterValues { !ends(it) } }
        retries.update { it + 1 }
        wake()
    }

    suspend fun run() = coroutineScope {
        paused.value = emptyMap()
        var seen = reconnect.count.value
        var retried = retries.value
        fun startOverIfReleased() {
            if (retries.value == retried) return
            retried = retries.value
            backoff.reset()
        }
        while (true) {
            if (reconnect.count.value != seen) {
                seen = reconnect.count.value
                paused.update { held -> held.filterValues { !it.cuttable } }
                backoff.reset()
            }
            startOverIfReleased()
            if (Unit in paused.value) {
                wakes.receive()
                continue
            }
            val items = catchNonCancel({ e ->
                log.error("outbox_step_failed", "queue" to name, "step" to "next", cause = e)
                null
            }) { next() }
            if (items == null) {
                pace.pause(backoff.next(UNREAD_QUEUE_CAP))
                continue
            }
            val item = items.firstOrNull { key(it) !in paused.value }
            if (item == null) {
                wakes.receive()
                continue
            }
            val since = reconnect.count.value
            try {
                send(item)
                backoff.reset()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                when (val outcome = settle(item, e)) {
                    SendOutcome.Done -> backoff.reset()
                    is SendOutcome.Retry -> {
                        startOverIfReleased()
                        pause(item, outcome, since)
                    }
                }
            }
        }
    }

    private suspend fun settle(item: T, e: Exception): SendOutcome = catchNonCancel({ failure ->
        log.error("outbox_step_failed", "queue" to name, "step" to "classify", cause = failure)
        SendOutcome.Retry()
    }) { classify(item, e) }

    private fun CoroutineScope.pause(item: T, retry: SendOutcome.Retry, since: Int) {
        // Added on top of a given wait, never taken off it: clients refused together must not return together.
        val wait = retry.wait?.let { it + it * (random.nextDouble() * JITTER) } ?: backoff.next(retry.atMost)
        val pause = Pause(retry.reconnectCuts, byBackoff = retry.wait == null)
        paused.update { it + (key(item) to pause) }
        log.info("outbox_paused", "queue" to name, "wait_ms" to wait.inWholeMilliseconds, "cuttable" to retry.reconnectCuts)
        launch {
            when {
                retry.reconnectCuts -> reconnect.wait(wait, since)
                retry.wait == null -> pace.pause(wait)
                else -> delay(wait)
            }
            paused.update { if (it[key(item)] === pause) it - key(item) else it }
            wake()
        }
    }
}
