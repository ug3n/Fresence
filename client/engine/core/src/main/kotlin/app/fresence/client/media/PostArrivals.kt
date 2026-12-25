package app.fresence.client.media

import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.launchOwned
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.MediaItem
import app.fresence.model.RoomId
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Instant

private const val ARRIVALS_BUFFER = 64

// A live post of another account with notify_at: the platform notifies once per media id.
data class PostArrival(val room: RoomId, val item: MediaItem)

// Finds the notified posts of others among the live items. The notified ids live in sync.pb until their post
// expires, so a reconnect, a reset snapshot or a restart does not notify again. A post notified before this install
// first synced its room is history: it is recorded without a notification.
internal class PostArrivals(
    private val env: CoreEnv,
    private val items: Flow<Map<RoomId, List<MediaItem>>>,
    private val account: Flow<AccountId?>,
    private val syncedAt: Flow<Map<RoomId, Instant>>,
    private val sync: SyncStore,
    private val serverClock: ServerClock,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val mutableArrivals = MutableSharedFlow<PostArrival>(extraBufferCapacity = ARRIVALS_BUFFER)

    val arrivals: SharedFlow<PostArrival> = mutableArrivals.asSharedFlow()

    fun start() {
        env.launchOwned(jobs) {
            combine(items.distinctUntilChanged(), account.distinctUntilChanged(), syncedAt.distinctUntilChanged(), ::notice).collect {}
        }
    }

    fun close() {
        jobs.cancel()
    }

    fun notifiedIds(): Set<String> = sync.state.value.notified_posts.keys

    suspend fun catchUp(items: Map<RoomId, List<MediaItem>>, me: AccountId?, syncedAt: Map<RoomId, Instant>, notifiedBefore: Set<String>): List<PostArrival> {
        notice(items, me, syncedAt)
        return notifiedOf(items, me, syncedAt).filter { isFresh(it, syncedAt) && it.item.ref.id.bytes.hex() !in notifiedBefore }
    }

    private fun notifiedOf(items: Map<RoomId, List<MediaItem>>, me: AccountId?, syncedAt: Map<RoomId, Instant>): List<PostArrival> {
        if (me == null) return emptyList()
        return items.filterKeys { it in syncedAt }.flatMap { (room, list) -> list.map { PostArrival(room, it) } }
            .filter { it.item.owner != me && it.item.notifyAt != null }
            .distinctBy { it.item.ref.id }
    }

    private fun isFresh(arrival: PostArrival, syncedAt: Map<RoomId, Instant>) = checkNotNull(arrival.item.notifyAt) >= syncedAt.getValue(arrival.room)

    private suspend fun notice(items: Map<RoomId, List<MediaItem>>, me: AccountId?, syncedAt: Map<RoomId, Instant>) {
        val notified = notifiedOf(items, me, syncedAt)
        if (notified.isEmpty()) return
        var arrived = emptyList<PostArrival>()
        sync.update { cache ->
            val now = serverClock.now()
            val kept = cache.notified_posts.filterValues { instantOf(it) > now }
            arrived = notified.filter { it.item.ref.id.bytes.hex() !in kept }
            if (arrived.isEmpty() && kept.size == cache.notified_posts.size) {
                cache
            } else {
                cache.copy(notified_posts = kept + arrived.associate { it.item.ref.id.bytes.hex() to wireOf(it.item.expiresAt) })
            }
        }
        arrived.filter { isFresh(it, syncedAt) }
            .sortedBy { it.item.notifyAt }
            .forEach(mutableArrivals::tryEmit)
    }
}
