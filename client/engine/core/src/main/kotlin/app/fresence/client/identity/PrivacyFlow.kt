package app.fresence.client.identity

import app.fresence.client.crypto.instantOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.privacyOf
import app.fresence.model.AccountContent
import app.fresence.model.heldRooms
import app.fresence.model.incognitoInEffect
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Instant

private fun endOf(content: AccountContent, now: Instant): Instant? {
    val held = heldRooms(content, now)
    val ends = listOfNotNull(incognitoInEffect(content, now)?.until) + content.room_incognito.filterKeys { it in held }.values.mapNotNull { it.until }
    return ends.minOfOrNull(::instantOf)
}

private data class Judged(val privacy: Privacy, val at: Instant)

// The one derivation of what the account hides, from the Ready content and the clock; a state that is not Ready keeps
// the last value. The value and the instant it was judged at are one emitted object, so collectors and readers agree.
// The instant advances only with the flow (a content change, or the monotonic wait for the end of a hold), never by a
// wall clock read in a reader. `at` is the same function over a state the caller already holds, for a snapshot that
// must not mix revisions.
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class PrivacyFlow(private val env: CoreEnv, private val state: StateFlow<IdentityState>) : StateFlow<Privacy> {
    private val judged = state.filterIsInstance<IdentityState.Ready>().map { it.shown }.distinctUntilChanged()
        .transformLatest { content ->
            var now = env.clock.now()
            while (true) {
                emit(Judged(privacyOf(content, now), now))
                val end = endOf(content, now) ?: break
                delay(end - env.clock.now())
                now = maxOf(env.clock.now(), end)
            }
        }
        .stateIn(env.scope, SharingStarted.Eagerly, initial())

    private fun initial(): Judged {
        val now = env.clock.now()
        val ready = state.value as? IdentityState.Ready ?: return Judged(Privacy(), now)
        return Judged(privacyOf(ready.shown, now), now)
    }

    override val value: Privacy get() = judged.value.privacy

    override val replayCache: List<Privacy> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<Privacy>): Nothing {
        judged.map { it.privacy }.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }

    fun at(shown: IdentityState): Privacy = (shown as? IdentityState.Ready)?.let { privacyOf(it.shown, judged.value.at) } ?: value
}
