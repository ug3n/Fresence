package app.fresence.client.integrations

import app.fresence.client.crypto.instantOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.model.AccountContent
import app.fresence.model.ClientError
import app.fresence.model.IntegrationsState
import app.fresence.model.OwnKeyView
import app.fresence.model.toWire
import fresence.content.v1.IntegrationKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import okio.IOException
import kotlin.time.Instant

private const val MAX_KEY_LENGTH = 256

internal interface EditableAccount {
    val content: StateFlow<AccountContent>

    suspend fun edit(block: (AccountContent) -> AccountContent)
}

internal class IntegrationKeyStore(private val env: CoreEnv, private val data: EditableAccount, private val providers: Map<String, KeyProvider>) {
    val state: StateFlow<IntegrationsState> = data.content.map(::viewOf)
        .stateIn(env.scope, SharingStarted.Eagerly, viewOf(data.content.value))

    suspend fun add(provider: String, key: String) {
        val known = providers[provider] ?: throw ClientError.Failed("provider_unknown")
        val clean = key.trim()
        if (!validKey(clean)) throw ClientError.Failed("key_invalid")
        when (val answer = known.checker.check(clean)) {
            is KeyAnswer.Ok -> Unit
            KeyAnswer.Rejected -> throw ClientError.Failed("key_rejected")
            KeyAnswer.RateLimited -> throw ClientError.Limit("key_check_rate_limited", null)
            is KeyAnswer.Failed -> throw checkFailure(provider, answer.error)
        }
        val now = env.clock.now()
        data.edit { content ->
            if (content.keys.any { it.provider == provider && it.key == clean }) {
                content
            } else {
                content.copy(keys = content.keys.filter { it.provider != provider } + IntegrationKey(provider = provider, key = clean, added_at = now.toWire()))
            }
        }
        env.log.info("integration_key_added", "provider" to provider)
    }

    suspend fun remove(provider: String) {
        data.edit { content -> content.copy(keys = content.keys.filter { it.provider != provider }) }
        env.log.info("integration_key_removed", "provider" to provider)
    }

    private fun validKey(key: String): Boolean = key.isNotEmpty() && key.length <= MAX_KEY_LENGTH && key.none { it.isWhitespace() || it.isISOControl() }

    private fun checkFailure(provider: String, error: Throwable): ClientError = when (error) {
        is ClientError -> error
        is IOException -> ClientError.Offline
        else -> {
            env.log.error("integration_check_failed", "provider" to provider, cause = error)
            ClientError.Failed("key_check_failed")
        }
    }
}

internal fun viewOf(content: AccountContent): IntegrationsState =
    IntegrationsState(own = content.keys.sortedBy { it.provider }.map { OwnKeyView(it.provider, tailOf(it.key), timeOf(it.added_at)) })

private const val TAIL_LENGTH = 4
private const val TAIL_MIN_KEY_LENGTH = 12

private fun tailOf(key: String): String = if (key.length >= TAIL_MIN_KEY_LENGTH) key.takeLast(TAIL_LENGTH) else ""

private fun timeOf(wire: com.squareup.wire.Instant?): Instant? = wire?.let(::instantOf)
