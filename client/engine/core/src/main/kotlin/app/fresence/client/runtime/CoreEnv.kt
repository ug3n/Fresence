package app.fresence.client.runtime

import app.fresence.model.ClientError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

interface Logger {
    fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)
    fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)
    fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)
    fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable? = null)
}

class CoreEnv(
    val scope: CoroutineScope,
    val dispatchers: CoreDispatchers,
    val clock: CoreClock,
    val log: Logger,
    val busy: Busy = Busy(),
    val pace: Pace = Pace.Real,
    val linkPoll: Duration = DEFAULT_LINK_POLL,
    val sendsPerLeaf: Long = DEFAULT_SENDS_PER_LEAF,
    val publishGap: Duration = DEFAULT_PUBLISH_GAP,
    val joinAnswerWait: Duration = DEFAULT_JOIN_ANSWER_WAIT,
    val recordCopyWait: Duration = DEFAULT_RECORD_COPY_WAIT,
    val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
)

val DEFAULT_RECORD_COPY_WAIT = 60.seconds

val DEFAULT_LINK_POLL = 1.seconds

val DEFAULT_PUBLISH_GAP = 1.seconds

val DEFAULT_JOIN_ANSWER_WAIT = 3.seconds

// Half of MAX_FORWARD_DISTANCE in native/src/device.rs: a reader of a compacted log may jump over all of them at once.
const val DEFAULT_SENDS_PER_LEAF = 10_000L

// Work the stream started and has not finished: feed intake, key exchange, account data catch-up. Downloads, uploads
// and refresh fetches are not counted, so idle means the batch is applied, not that everything settled.
class Busy {
    private val count = MutableStateFlow(0)

    fun enter() = count.update { it + 1 }

    fun leave() = count.update { it - 1 }

    suspend fun <T> track(block: suspend () -> T): T {
        enter()
        try {
            return block()
        } finally {
            leave()
        }
    }

    suspend fun awaitIdle() {
        count.first { it == 0 }
    }
}

internal fun CoreEnv.launchOwned(jobs: Job, block: suspend () -> Unit) {
    scope.launch(jobs + dispatchers.default, start = CoroutineStart.UNDISPATCHED) { block() }
}

// What the user confirmed outlives the caller: a page closed by Back cancels its own call, not the action.
internal suspend fun CoreEnv.confirmed(action: suspend () -> Unit) = scope.async(dispatchers.default) {
    try {
        action()
    } catch (e: ClientError) {
        log.info("confirmed_action_failed", cause = e)
        throw e
    }
}.await()

// A value computed from the current values of its sources, again on every change of any of them. The initial value
// comes from the same compute, so it can never disagree with the first emission.
internal fun <R> CoreEnv.derived(vararg sources: Flow<*>, compute: () -> R): StateFlow<R> =
    combine(sources.asList()) { compute() }.stateIn(scope, SharingStarted.Eagerly, compute())
