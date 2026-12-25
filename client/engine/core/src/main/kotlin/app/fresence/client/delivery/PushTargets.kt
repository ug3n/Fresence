package app.fresence.client.delivery

import app.fresence.client.identity.IdentityState
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.isIoOutcome
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.SyncStore
import fresence.delivery.v1.ClearPushTargetRequest
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.PushProvider
import fresence.delivery.v1.SetPushTargetRequest
import fresence.local.v1.PushTargetWish
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val NOTHING_WANTED = PushTargetWish(synced = true)

internal class PushTargets(
    private val env: CoreEnv,
    private val rpc: DeliveryServiceClient,
    private val session: Session,
    private val identity: StateFlow<IdentityState>,
    private val sync: SyncStore,
    private val reconnect: Reconnect,
) {
    suspend fun set(provider: PushProvider, token: String) {
        require(provider != PushProvider.PUSH_PROVIDER_UNSPECIFIED && token.isNotBlank()) { "invalid push target" }
        want(SetPushTargetRequest(provider = provider, token = token))
    }

    suspend fun clear() = want(SetPushTargetRequest())

    private suspend fun want(target: SetPushTargetRequest) = sync.update { cache ->
        val wish = cache.push_target ?: NOTHING_WANTED
        if ((wish.target ?: SetPushTargetRequest()) == target) cache else cache.copy(push_target = PushTargetWish(target, synced = false))
    }

    fun start() {
        env.scope.launch(env.dispatchers.default) {
            val ready = identity.map { it is IdentityState.Ready }.distinctUntilChanged()
            val unsynced = sync.state.map { (it.push_target ?: NOTHING_WANTED).takeUnless { wish -> wish.synced } }
            combine(unsynced, ready, session.halted) { wish, ready, halted -> wish?.target.takeIf { ready && halted == null } }
                .distinctUntilChanged()
                .collectLatest { target -> if (target != null) register(target) }
        }
    }

    private suspend fun register(target: SetPushTargetRequest) {
        val backoff = Backoff(1.seconds, 1.minutes, Random.Default)
        var failures = 0
        while (true) {
            val since = reconnect.count.value
            val sent = catchNonCancel({ error ->
                failures++
                if (error.isIoOutcome()) {
                    env.log.warn("push_target_sync_failed", "failures" to failures, cause = error)
                } else {
                    env.log.error("push_target_sync_failed", "failures" to failures, cause = error)
                }
                false
            }) {
                session.call {
                    if (target.token.isEmpty()) rpc.ClearPushTarget().execute(ClearPushTargetRequest()) else rpc.SetPushTarget().execute(target)
                }
                true
            }
            if (sent) break
            reconnect.backOff(backoff, since)
        }
        sync.update { cache ->
            val wish = cache.push_target
            if (wish?.target == target) cache.copy(push_target = wish.copy(synced = true)) else cache
        }
    }
}
