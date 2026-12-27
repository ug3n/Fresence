package app.fresence.client.delivery

import app.fresence.client.crypto.instantOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.ServerClock
import app.fresence.client.store.SyncStore
import app.fresence.model.NoticeId
import app.fresence.model.ServerNoticeView
import fresence.delivery.v1.ServerNotice
import fresence.local.v1.SyncCache
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration

// Kept in sync.pb, so the notice is erased with the account it came to.
internal class ServerNotices(env: CoreEnv, private val sync: SyncStore, private val serverClock: ServerClock) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val live: StateFlow<ServerNoticeView?> =
        combine(sync.state.map(::noticeOf).distinctUntilChanged(), serverClock.offsets) { notice, _ -> notice }
            .transformLatest { notice ->
                if (notice != null && timeLeft(notice).isPositive()) {
                    emit(notice)
                    delay(timeLeft(notice))
                }
                emit(null)
            }
            .stateIn(env.scope, SharingStarted.Eagerly, noticeOf(sync.state.value)?.takeIf { timeLeft(it).isPositive() })

    suspend fun receive(wire: ServerNotice) = sync.update { it.copy(server_notice = wire.takeIf { notice -> notice.id.size > 0 }) }

    suspend fun markRead(id: NoticeId) {
        sync.update { if (it.server_notice?.id == id.bytes) it.copy(read_notice_id = id.bytes) else it }
        sync.flush()
    }

    private fun timeLeft(notice: ServerNoticeView): Duration = notice.endsAt - serverClock.now()

    private fun noticeOf(cache: SyncCache): ServerNoticeView? {
        val wire = cache.server_notice ?: return null
        val sentAt = wire.sent_at ?: return null
        val endsAt = wire.ends_at ?: return null
        return ServerNoticeView(NoticeId(wire.id), wire.text, instantOf(sentAt), instantOf(endsAt), read = wire.id == cache.read_notice_id)
    }
}
