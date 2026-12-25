package app.fresence.client.integrations

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.backoffDelay
import app.fresence.model.AccountContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val WINDOW = 1.minutes
private val BACKOFF_FIRST = 1.minutes
private val BACKOFF_CAP = 1.hours
private val REJECTED_HOLD = 1.hours

private data class Use(val calls: List<Duration> = emptyList(), val blockedUntil: Duration? = null, val strikes: Int = 0)

private enum class Take { Granted, Blocked, Throttled }

// Calls a provider with the own key, which is skipped while it is rejected or backing off after a rate-limit answer.
// Calls per key are capped per minute on this device.
internal class Keyring(private val env: CoreEnv, private val content: () -> AccountContent, private val callsPerMinute: (String) -> Int?) : IntegrationKeys {
    private val uses = MutableStateFlow<Map<String, Use>>(emptyMap())

    override fun has(provider: String): Boolean = keyOf(provider) != null

    override suspend fun <T : Any> call(provider: String, request: suspend (key: String) -> KeyAnswer<T>): T? {
        val cap = callsPerMinute(provider) ?: return null
        val key = keyOf(provider) ?: return null
        if (take(key, cap) != Take.Granted) return null
        when (val answer = request(key)) {
            is KeyAnswer.Ok -> {
                uses.update { it + (key to (it[key] ?: Use()).copy(strikes = 0)) }
                return answer.value
            }
            KeyAnswer.RateLimited -> backOff(provider, key)
            KeyAnswer.Rejected -> reject(provider, key)
            is KeyAnswer.Failed -> env.log.warn("integration_call_failed", "provider" to provider, cause = answer.error)
        }
        return null
    }

    private fun keyOf(provider: String): String? = content().keys.firstOrNull { it.provider == provider }?.key

    private fun take(key: String, cap: Int): Take {
        var outcome = Take.Granted
        val now = env.clock.monotonic()
        uses.update { current ->
            val use = current[key] ?: Use()
            val recent = use.calls.filter { now - it < WINDOW }
            outcome = when {
                use.blockedUntil != null && now < use.blockedUntil -> Take.Blocked
                recent.size >= cap -> Take.Throttled
                else -> Take.Granted
            }
            if (outcome == Take.Granted) current + (key to use.copy(calls = recent + now, blockedUntil = null)) else current
        }
        return outcome
    }

    private fun backOff(provider: String, key: String) {
        val now = env.clock.monotonic()
        var wait = BACKOFF_FIRST
        uses.update { current ->
            val use = current[key] ?: Use()
            wait = backoffDelay(use.strikes, BACKOFF_FIRST, BACKOFF_CAP)
            current + (key to use.copy(blockedUntil = now + wait, strikes = use.strikes + 1))
        }
        env.log.info("integration_key_rate_limited", "provider" to provider, "wait_seconds" to wait.inWholeSeconds)
    }

    private fun reject(provider: String, key: String) {
        val now = env.clock.monotonic()
        uses.update { current -> current + (key to (current[key] ?: Use()).copy(blockedUntil = now + REJECTED_HOLD)) }
        env.log.warn("integration_key_rejected", "provider" to provider)
    }
}
