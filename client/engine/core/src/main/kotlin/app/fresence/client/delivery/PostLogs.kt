package app.fresence.client.delivery

import app.fresence.client.identity.IdentityState
import app.fresence.client.store.OutboxStore
import app.fresence.model.RoomId
import fresence.content.v1.SectionContent
import okio.ByteString

internal fun interface OwnLogs {
    // Reads these groups and every room of these posts, and returns the posts another own device may still have taken back,
    // all of them when one of the groups was not read.
    suspend fun read(groups: Collection<ByteString>, posts: Set<String>): Set<String>
}

internal suspend fun OwnLogs.catchUp(groups: Collection<ByteString>) {
    read(groups, emptySet())
}

// Before a post some own device already wrote or queued goes out changed: the ones that may have been taken back meanwhile.
internal suspend fun OwnLogs.unreadPosts(
    outbox: OutboxStore,
    planned: Map<RoomId, SectionContent>,
    logged: Map<RoomId, SectionContent>,
    inLogs: () -> Set<String>,
): Set<String> {
    val changed = outbox.state.value.changedPosts(planned, logged, inLogs)
    return if (changed.isEmpty()) emptySet() else read(emptyList(), changed)
}

internal class PostLogs(
    private val outbox: OutboxStore,
    private val store: ContentStore,
    private val me: () -> IdentityState.Ready?,
    private val rooms: () -> Set<RoomId>,
    private val readToEnd: suspend (Collection<ByteString>) -> Set<ByteString>,
) : OwnLogs {
    override suspend fun read(groups: Collection<ByteString>, posts: Set<String>): Set<String> {
        if (posts.isEmpty()) {
            readToEnd(groups)
            outbox.applyWithdrawals(store, me(), rooms())
            return emptySet()
        }
        val doubted = outbox.applyWithdrawals(store, me(), rooms())
        val logged = me()?.let { store.roomsOfPosts(it.account, rooms()) }.orEmpty()
        val roomsOf = posts.associateWith { logged[it].orEmpty() + wantedRooms(it).orEmpty() }
        val read = readToEnd((groups + roomsOf.values.flatten()).distinct())
        val doubtful = outbox.applyWithdrawals(store, me(), rooms()) { wanted ->
            wanted.key in doubted && roomsOf[wanted.key]?.let { read.containsAll(it + wanted.rooms) } == true
        }
        if (!read.containsAll(groups)) return posts
        return roomsOf.filter { (post, before) ->
            val wanted = wantedRooms(post)
            wanted != null && (post in doubtful || !read.containsAll(before + wanted))
        }.keys
    }

    private fun wantedRooms(post: String): List<ByteString>? = outbox.state.value.media.firstOrNull { it.key == post }?.rooms
}
