package app.fresence.client.delivery

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.identity.AddedDevice
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.lastAddSeq
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.RepeatsDone
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import okio.ByteString
import okio.ByteString.Companion.toByteString

internal class RepeatsDoneWriter(
    private val env: CoreEnv,
    private val identity: StateFlow<IdentityState>,
    private val rooms: Rooms,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val liveObjects: LiveObjects,
    private val addedDevice: AddedDevice,
    private val crypto: () -> MlsCrypto,
    private val reconnect: Reconnect,
) {
    private data class Notice(val device: ByteString, val addSeq: Long, val connection: Int)

    suspend fun run() {
        val tried = HashSet<Notice>()
        merge(
            store.changed.onSubscription { emit(ByteString.EMPTY) }.map { },
            rooms.state.map { },
            rooms.synced.map { },
            identity.map { },
            writer.queued.map { },
            reconnect.count.map { },
        ).conflate().collect {
            catchNonCancel({ e -> env.log.info("repeats_done_failed", cause = e) }) { write(tried) }
        }
    }

    private suspend fun write(tried: MutableSet<Notice>) {
        val me = identity.value as? IdentityState.Ready ?: return
        if (!rooms.synced.value || rooms.state.value.accountGroupAddSeq == 0L || addedDevice.waits()) return
        val group = accountGroupId(me.account)
        val id = group.toByteString()
        // The members are read before the seq: a device added in between is left for the next pass, not told too early.
        val others = crypto().members(group).map { it.key.toByteString() }.filter { it != me.device.bytes }
        val addSeq = store.store.lastAddSeq(id)
        val told = (store.all(id).map { it.content } + writer.queued(group)).mapNotNull { it.repeats_done }
            .filter { it.added_seq >= addSeq }
            .mapTo(HashSet()) { it.device }
        val due = others.filter { it !in told }.map { Notice(it, addSeq, reconnect.count.value) }.filter { it !in tried }
        if (due.isEmpty() || liveObjects.owes(me, RoomId(id), addSeq)) return
        for (notice in due) {
            tried += notice
            writer.queue(group, Content(repeats_done = RepeatsDone(device = notice.device, added_seq = addSeq)))
        }
    }
}
