package app.fresence.client.pushed

import app.fresence.client.collect.Elements
import app.fresence.client.collect.PUSHED_PREFIX
import app.fresence.client.crypto.durationOf
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Privacy
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.PushedStore
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.model.lookViolation
import fresence.content.v1.Bytes
import fresence.content.v1.Card
import fresence.content.v1.Element
import fresence.content.v1.Fraction
import fresence.content.v1.Value
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

const val MAX_VALUE_TEXT_BYTES = 200
private const val MAX_NAMES = 64
private const val MAX_PARTS = 256
private val DEFAULT_LIFETIME = 24.hours
private val RENEW_CHECK = 1.minutes
private val MIN_WAIT = 10.milliseconds
private val NAME = Regex("[a-z0-9_-]{1,32}")

enum class PushedFailure(val code: String) {
    INVALID_NAME("invalid_name"),
    INVALID_VALUE("invalid_value"),
    TOO_MANY_NAMES("too_many_names"),
    UNKNOWN_NAME("unknown_name"),
    NO_ACCOUNT("no_account"),
}

class PushedValueException(val failure: PushedFailure, message: String) : Exception(message)

// onCard: some card of the account has a tile with the value. hidden: incognito keeps it from every room that would get it.
data class PushReply(val onCard: Boolean, val hidden: Boolean)

// expiresAt: null when the value never expires. Both instants are on server time.
data class PushedValue(val name: String, val value: Value, val setAt: Instant, val expiresAt: Instant?)

internal class PushedAccount(val content: AccountContent, val device: DeviceId, val rooms: Set<RoomId>, val privacy: Privacy)

// The values local programs push under a name. A value is published as the element set_<name> while a card has a tile for it.
class PushedValues internal constructor(
    env: CoreEnv,
    private val store: PushedStore,
    private val serverClock: ServerClock,
    private val account: () -> PushedAccount?,
) {
    private val clock = env.clock

    val values: StateFlow<Map<String, PushedValue>> =
        store.state.map(::read).stateIn(env.scope, SharingStarted.Eagerly, read(store.state.value))

    private val release = MutableStateFlow(PushedRelease(store.state.value, clock.monotonic()))

    internal val released: StateFlow<PushedRelease> = release.asStateFlow()

    // Releases values to the publisher, drops them as they expire and calls due whenever what should be published may
    // have changed with time.
    internal suspend fun run(due: () -> Unit) {
        store.state.collectLatest { held ->
            while (true) {
                val gap = pass()
                due()
                if (held.isEmpty()) break
                val expiry = held.values.mapNotNull { it.expiresAt }.minOrNull()?.let { it - serverClock.now() }
                delay(listOfNotNull(gap, expiry, RENEW_CHECK).min().coerceAtLeast(MIN_WAIT))
                dropExpired()
            }
        }
    }

    // In incognito nothing is sent, so nothing is held back: the value shown after it is the last one.
    private fun pass(): Duration? {
        val gap = if (account()?.privacy?.incognito == true) Duration.ZERO else RELEASE_GAP
        return release.updateAndGet { it.step(store.state.value, clock.monotonic(), gap) }.wait
    }

    private suspend fun dropExpired() {
        try {
            store.edit { held -> held.filterValues { it.expiresAfter(serverClock.now()) } }
        } catch (_: ClientError.Failed) {
            return
        }
    }

    // A lifetime of zero means no expiry.
    suspend fun set(name: String, value: Value, lifetime: Duration = DEFAULT_LIFETIME): PushReply {
        signedIn()
        if (!NAME.matches(name)) refuse(PushedFailure.INVALID_NAME, "a name is up to 32 of a-z, 0-9, - and _")
        if (!value.isValid() || lifetime.isNegative()) refuse(PushedFailure.INVALID_VALUE, "invalid value")
        store.edit { held ->
            val now = serverClock.now()
            val live = held.filterValues { it.expiresAfter(now) }
            if (name !in live && live.size >= MAX_NAMES) refuse(PushedFailure.TOO_MANY_NAMES, "at most $MAX_NAMES names")
            val ttl = lifetime.takeIf { it > Duration.ZERO }?.let(::wireDuration)
            live + (name to Element(id = name, value_ = value, observed_at = wireOf(now), valid_for = ttl))
        }
        pass()
        return reach(name)
    }

    suspend fun clear(name: String) {
        signedIn()
        store.edit { held ->
            if (held[name]?.expiresAfter(serverClock.now()) != true) refuse(PushedFailure.UNKNOWN_NAME, "no value named $name")
            held - name
        }
    }

    fun live(): List<PushedValue> {
        signedIn()
        val now = serverClock.now()
        return read(store.state.value).values.filter { value -> value.expiresAt?.let { it > now } ?: true }.sortedBy { it.name }
    }

    fun reach(name: String): PushReply {
        val account = signedIn()
        val id = PUSHED_PREFIX + name
        fun has(card: Card) = Elements.references(card).any { it.element == id && (it.device.size == 0 || it.device == account.device.bytes) }
        val onCard = (listOfNotNull(account.content.main_card) + account.content.room_cards.values).any(::has)
        val reached = account.rooms.filter { has(cardFor(account.content, it)) }
        val held = reached.isNotEmpty() && reached.all { it in account.privacy.hiddenRooms }
        return PushReply(onCard, account.privacy.incognito || held)
    }

    private fun signedIn(): PushedAccount = account() ?: refuse(PushedFailure.NO_ACCOUNT, "no account on this device")

    private fun refuse(failure: PushedFailure, message: String): Nothing = throw PushedValueException(failure, message)

    private fun read(held: Map<String, Element>): Map<String, PushedValue> = held.mapValues { (name, element) ->
        PushedValue(name, checkNotNull(element.value_), instantOf(checkNotNull(element.observed_at)), element.expiresAt)
    }
}

internal val Element.expiresAt: Instant? get() = valid_for?.let { instantOf(checkNotNull(observed_at)) + durationOf(it) }

internal fun Element.expiresAfter(now: Instant): Boolean = expiresAt?.let { it > now } ?: true

private fun fits(text: String) = text.encodeToByteArray().size <= MAX_VALUE_TEXT_BYTES

private fun Value.isValid(): Boolean {
    val bytes = bytes
    val time = time
    val fraction = fraction ?: bytes?.fraction
    val label = text ?: fraction?.label
    return listOfNotNull(text, this.fraction, bytes, time).size == 1 &&
        (label == null || (fits(label.text) && fits(label.subtext))) &&
        (fraction == null || fraction.isValid()) &&
        (bytes == null || bytes.isValid()) &&
        (time == null || time.time != null || time.since != null) &&
        lookViolation() == null
}

private fun Fraction.isValid() = fill in 0f..1f && parts.size <= MAX_PARTS && parts.all { it in 0f..1f }

private fun Bytes.isValid() = fraction != null && used_bytes >= 0 && total_bytes > 0
