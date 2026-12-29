package app.fresence.client.rpc

import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.pause
import app.fresence.model.ClientError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val FREED_FIRST = 1.minutes
private val FREED_CAP = 1.hours

// A write refused until space is freed is held whatever its content turns into; one refused for good only while the
// content stays the same.
internal class RefusedWrites<K : Any>(private val pace: Pace, private val random: Random = Random.Default) {
    private class Refusal(val content: Any, val error: ClientError, val backoff: Backoff, val passes: LimitPasses, val due: Boolean = false)

    private class Wait<K>(val key: K, val refusal: Any, val end: Duration)

    private val refusals = MutableStateFlow<Map<K, Refusal>>(emptyMap())
    private val waits = Channel<Wait<K>>(Channel.UNLIMITED)

    val errors: Flow<Map<K, ClientError>> = refusals.map { held -> held.mapValues { it.value.error } }

    fun refuse(key: K, content: Any, failure: ClientError): Boolean {
        val passes = failure.limitKind()?.passes
        if (passes != LimitPasses.WhenFreed && passes != LimitPasses.Never) return false
        val backoff = refusals.value[key]?.backoff ?: Backoff(FREED_FIRST, FREED_CAP, random)
        val refusal = Refusal(content, failure, backoff, passes)
        refusals.update { it + (key to refusal) }
        if (passes == LimitPasses.WhenFreed) waits.trySend(Wait(key, refusal, pace.now() + backoff.next()))
        return true
    }

    fun accepted(key: K) {
        refusals.update { it - key }
    }

    fun waiting(): Set<K> = refusals.value.filterValues { it.passes == LimitPasses.WhenFreed && !it.due }.keys

    fun held(): Set<K> = refusals.value.filterValues { !it.due }.keys

    fun forgetAll() {
        refusals.value = emptyMap()
    }

    fun holds(key: K, content: Any): Boolean {
        val refusal = refusals.value[key] ?: return false
        return if (refusal.passes == LimitPasses.Never) refusal.content == content else !refusal.due
    }

    suspend fun wakeWhenDue(wake: () -> Unit): Unit = coroutineScope {
        for (wait in waits) {
            launch {
                pace.pause(wait.end - pace.now())
                refusals.update { held ->
                    val refusal = held[wait.key]?.takeIf { it === wait.refusal } ?: return@update held
                    held + (wait.key to Refusal(refusal.content, refusal.error, refusal.backoff, refusal.passes, due = true))
                }
                wake()
            }
        }
    }
}
