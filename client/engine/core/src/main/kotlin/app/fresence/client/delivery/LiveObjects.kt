package app.fresence.client.delivery

import app.fresence.client.delivery.feed.RoomFeed
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.RoomsState
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.launchOwned
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import okio.ByteString
import okio.ByteString.Companion.toByteString

// A new device reads only what is written after its Add, so every member account writes its live objects of the room again,
// and the account's own devices write the account data of the account group, which counts here as one more room.
// The need is a level: the group row keeps the seq of the newest Add, and an object of this account logged before it is
// still owed, whether this run of the app saw the Add or not. An object logged after it is sent, so the first device to
// write does the rest and a race only writes twice; a queued write of the object reaches the new device itself and must
// not be replaced by the older logged body, and the object is taken up again when that write leaves the queue without
// reaching the log. A reconnect takes up what a refusal left owed. Each content kind registers which objects it owns and
// how one is written again. A deletion is owed too: a sibling that missed it writes the deleted object again, and only the
// tombstone outvotes that copy on the new device. Expired posts are not live in the section plan.
internal class LiveObjects(
    private val env: CoreEnv,
    private val identity: StateFlow<IdentityState>,
    private val rooms: Rooms,
    private val store: ContentStore,
    private val feed: RoomFeed,
    private val reconnect: Reconnect,
) {
    private class Kind(val owns: (Written) -> Boolean, val resend: suspend (RoomId, Written) -> Unit)

    private data class Pass(val addSeq: Long, val connection: Int, val leftToOutbox: Set<String>)

    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val kinds = ArrayList<Kind>()

    fun register(owns: (Written) -> Boolean, resend: suspend (RoomId, Written) -> Unit) {
        kinds += Kind(owns, resend)
    }

    fun start() {
        env.launchOwned(jobs) {
            val passed = HashMap<RoomId, Pass>()
            combine(rooms.synced, rooms.state, identity, feed.writesQueued, reconnect.count) { synced, state, me, _, connection ->
                (if (synced) addsOf(state, me) else emptyMap()) to connection
            }.collect { (adds, connection) ->
                for ((room, seq) in adds) {
                    val last = passed[room]
                    val again = last != null && last.addSeq == seq && last.connection == connection
                    val waiting = if (again) last.leftToOutbox.intersect(feed.queuedKeys(room)) else emptySet()
                    // A rerun takes only the keys whose write has left the queue, so it cannot feed itself.
                    val only = if (again) last.leftToOutbox - waiting else null
                    if (only?.isEmpty() == true) continue
                    val failed = { e: Throwable ->
                        env.log.info("joiner_sync_failed", "room_id" to room.bytes.hex(), cause = e)
                        emptySet<String>()
                    }
                    passed[room] = Pass(seq, connection, waiting + catchNonCancel(failed) { resend(room, seq, only) })
                }
            }
        }
    }

    // For a wake that ends the process: returns once the log holds everything owed to the newest Adds. Scenes are left out,
    // a wake has no screen to draw them.
    suspend fun awaitSent() {
        combine(rooms.state, identity, store.changed.onSubscription { emit(ByteString.EMPTY) }) { state, me, _ ->
            me !is IdentityState.Ready || addsOf(state, me).none { (room, seq) -> owed(me, room, seq).any { !sceneKey(it.key) } }
        }.first { it }
    }

    fun close() {
        jobs.cancel()
    }

    private fun addsOf(state: RoomsState, identity: IdentityState): Map<RoomId, Long> {
        val me = identity as? IdentityState.Ready ?: return emptyMap()
        val joined = state.rooms.filterValues { entry -> entry.lastAddSeq > 0 && entry.policy?.members?.any { it.account == me.account.bytes } == true }
            .mapValues { it.value.lastAddSeq }
        if (state.accountGroupAddSeq == 0L) return joined
        return joined + (RoomId(accountGroupId(me.account).toByteString()) to state.accountGroupAddSeq)
    }

    private suspend fun resend(room: RoomId, addSeq: Long, only: Set<String>?): Set<String> {
        val me = identity.value as? IdentityState.Ready ?: return emptySet()
        fun owed() = owed(me, room, addSeq).filter { only == null || it.key in only }
        val leftToOutbox = HashSet<String>()
        for (stale in owed().sortedBy { repeatRank(it.content) }) {
            // Read again for each: the user may have written or deleted the object while the earlier ones went out.
            val written = owed().firstOrNull { it.key == stale.key && it.device == stale.device } ?: continue
            if (written.key in feed.queuedKeys(room)) {
                leftToOutbox += written.key
                continue
            }
            try {
                kindOf(written)?.resend?.invoke(room, written)
            } catch (e: ClientError) {
                env.log.info("joiner_sync_refused", "room_id" to room.bytes.hex(), cause = e)
            }
            // An edit may take the place of the queued repeat and be refused. A rerun leaves its own repeats out: one refused
            // for good would be queued again without end.
            val fullPass = only == null
            if (fullPass && written.key in feed.queuedKeys(room)) leftToOutbox += written.key
        }
        return leftToOutbox
    }

    private fun owed(me: IdentityState.Ready, room: RoomId, addSeq: Long): List<Written> =
        writtenBeforeTheAdd(store.all(room.bytes), me.account, me.device, addSeq).filter { kindOf(it) != null }

    private fun kindOf(written: Written): Kind? = kinds.firstOrNull { it.owns(written) }
}

// A sibling device's section and scenes are that device's to write again, so only my own device's live ones count.
internal fun writtenBeforeTheAdd(all: List<Written>, account: AccountId, device: DeviceId, addSeq: Long): List<Written> = all.filter { w ->
    w.author == account && w.seq <= addSeq && if (perDevice(w.key)) w.device == device && w.content.tombstone == null else true
}
