package app.fresence.client.delivery

import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.namedWait
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.wire
import fresence.errors.v1.ErrorReason
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okio.ByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val TRIES = 5
private val FIRST = 1.seconds
private val CAP = 60.seconds

internal sealed interface Missed {
    fun logFields(): Array<Pair<String, String>> = emptyArray()

    data class Group(val id: ByteString) : Missed {
        override fun logFields() = arrayOf("group" to id.hex())
    }

    data class Chain(val account: AccountId) : Missed {
        override fun logFields() = arrayOf("account_id" to account.bytes.hex())
    }

    data object Pass : Missed
}

// What failed for a reason of its own, so it must not end the stream, which serves every room. Each is redone on the
// loop's backoff, then parked until a new notice names it or a new stream opens. A refusal that names a wait uses no
// try: it is redone, never sooner than named, until it passes.
internal class NoticeRetries(
    private val env: CoreEnv,
    reconnect: Reconnect,
    private val random: Random,
    private val staleGroups: StateFlow<Map<ByteString, Duration?>>,
    private val redo: suspend (Missed) -> Unit,
) {
    private val missed = MutableStateFlow(emptyMap<Missed, Duration?>())
    private val failures = MutableStateFlow(emptyMap<Missed, Int>())

    // One per item in an episode of named waits, from its first refusal until it is redone or fails for another reason.
    private val waits = MutableStateFlow(emptyMap<Missed, Backoff>())

    // Refused with a wait and not yet asked again.
    private val asleep = MutableStateFlow(emptySet<Missed>())
    private val redoing = MutableStateFlow(emptySet<Missed>())
    private val loop = OutboxLoop(
        name = "delivery_notice",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = FIRST,
        cap = CAP,
        random = random,
        key = { it },
        next = { due() },
        send = ::send,
        classify = ::classify,
    )

    suspend fun run(): Unit = coroutineScope {
        launch {
            staleGroups.collect { stale ->
                waits.update { held -> held.filterKeys { it !is Missed.Group || it.id in stale || it in missed.value } }
                loop.wake()
            }
        }
        loop.run()
    }

    fun waiting(item: Missed): Boolean = item in asleep.value && (item in missed.value || (item is Missed.Group && item.id in staleGroups.value))

    // Returns once each item was read, waits out a refusal or ran out of tries: true when nothing is left.
    suspend fun awaitIdle(): Boolean {
        merge(redoing, missed, staleGroups, failures, asleep).first { due().all { it in asleep.value } && redoing.value.isEmpty() }
        return missed.value.isEmpty() && staleGroups.value.isEmpty() && redoing.value.isEmpty()
    }

    fun add(item: Missed, wait: Duration?) {
        missed.update { it + (item to wait) }
        renew(item)
    }

    fun renew(item: Missed) {
        failures.update { it - item }
        loop.wake()
    }

    fun renewAll() {
        failures.value = emptyMap()
        loop.wake()
    }

    private fun due(): List<Missed> = (missed.value.keys + staleGroups.value.keys.map(Missed::Group)).filter { (failures.value[it] ?: 0) < TRIES }

    private suspend fun send(item: Missed) {
        asleep.update { it - item }
        // The refusal that brought the item here may name a wait: the first redo is not early either.
        if (item !in waits.value) namedBefore(item)?.let { throw ClientError.Limit(ErrorReason.ERROR_REASON_RATE_LIMITED.wire, it) }
        redoing.update { it + item }
        missed.update { it - item }
        try {
            catchNonCancel({ e ->
                missed.update { it + (item to e.namedWait()) }
                throw e
            }) { redo(item) }
        } finally {
            redoing.update { it - item }
        }
        failures.update { it - item }
        waits.update { it - item }
    }

    private fun namedBefore(item: Missed): Duration? = (item as? Missed.Group)?.let { staleGroups.value[it.id] } ?: missed.value[item]

    private fun waitOut(item: Missed, atLeast: Duration): SendOutcome {
        val backoff = waits.value[item] ?: Backoff(FIRST, CAP, random).also { new -> waits.update { it + (item to new) } }
        asleep.update { it + item }
        return SendOutcome.Retry(maxOf(atLeast, backoff.next()), reconnectCuts = false)
    }

    private fun classify(item: Missed, failure: Exception): SendOutcome {
        failure.namedWait()?.let { return waitOut(item, it) }
        waits.update { it - item }
        val count = (failures.value[item] ?: 0) + 1
        failures.update { it + (item to count) }
        if (count >= TRIES) {
            env.log.warn("delivery_retry_gave_up", *item.logFields(), cause = failure)
            return SendOutcome.Done
        }
        return SendOutcome.Retry()
    }
}
