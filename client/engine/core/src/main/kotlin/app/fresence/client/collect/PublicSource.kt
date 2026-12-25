package app.fresence.client.collect

import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.ClientError
import fresence.content.v1.Element
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val SLOT = 3.hours
private val FIRST_RETRY = 1.minutes
private val NOT_SEEN = Any()

// A source anyone could ask the public internet for, such as weather or chess. It is fetched once per slot at an
// offset chosen at random for this device, and only while active (the user is present and a card of the account
// shows it). held(id) is when the live own value was observed, kept across restarts: turning active without one
// fetches at once, and the slot it was observed in counts as fetched, so a restart does not spend a request again.
// A failure or a 429 waits with a doubling pause from a minute to a slot; a Reconnect ends the pause of an offline one.
class PublicSource(
    private val env: CoreEnv,
    private val id: String,
    private val fetch: suspend () -> Element?,
    private val publish: (Element) -> Unit,
    private val held: suspend (String) -> Instant?,
    private val reconnect: Reconnect,
    random: Random = Random.Default,
    private val slot: Duration = SLOT,
) {
    private val offset = (random.nextDouble() * slot.inWholeSeconds).toLong().seconds
    private val backoff = Backoff(FIRST_RETRY, slot, random)
    private var fetchedSlot: Long? = null
    private var seen: Any? = NOT_SEEN
    private var urgent = false

    // A changed input (the place, the chess user) is fetched at once, not at this device's offset in the slot.
    suspend fun run(active: Flow<Boolean>, input: Flow<Any?> = flowOf(Unit)) {
        combine(active, input) { on, value -> on to value }.distinctUntilChanged().collectLatest { (on, value) ->
            if (seen !== NOT_SEEN && seen != value) {
                urgent = true
                fetchedSlot = null
            }
            seen = value
            if (!on) return@collectLatest
            if (held(id) == null && fetchedSlot != slotOf(env.clock.now())) urgent = true
            fetchWhileActive()
        }
    }

    private fun slotOf(at: Instant): Long = at.epochSeconds / slot.inWholeSeconds

    private suspend fun fetchWhileActive() {
        while (true) {
            val now = env.clock.now()
            val index = slotOf(now)
            val due = Instant.fromEpochSeconds(index * slot.inWholeSeconds) + offset
            val next = when {
                urgent -> now
                fetchedSlot == index || held(id)?.let(::slotOf) == index -> due + slot
                else -> due
            }
            if (now < next) {
                delay(next - now)
                continue
            }
            val reconnects = reconnect.count.value
            val failure = catchNonCancel({ it }) {
                fetch()?.let(publish)
                null
            }
            if (failure == null) {
                fetchedSlot = index
                urgent = false
                backoff.reset()
            } else {
                val wait = (failure as? ClientError.Limit)?.retryAfter ?: backoff.next()
                env.log.info("collect_public_source_failed", "source" to id, "retry_in" to wait, cause = failure)
                when {
                    failure !is ClientError.Offline -> delay(wait)
                    reconnect.wait(wait, reconnects) -> backoff.reset()
                }
            }
        }
    }
}
