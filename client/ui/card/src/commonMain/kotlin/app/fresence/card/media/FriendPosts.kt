package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem

class RevealedPost(val id: String, val serial: Int)

@Stable
class FriendPosts internal constructor(val account: String, private val room: PostRound, val owner: PostRingEntry) {
    private var posts by mutableStateOf<List<SeriesItem>>(emptyList())
    private var seen by mutableStateOf<Set<String>?>(null)
    private var open: (String) -> Unit = {}
    internal var comesIntoSight: suspend () -> Unit = {}
        private set
    private var leftOn by mutableStateOf<String?>(null)

    var revealed by mutableStateOf<RevealedPost?>(null)
        private set

    var arriving by mutableStateOf(false)
        internal set

    internal val hasNew: Boolean get() = unseen.isNotEmpty()
    private val unseen: List<SeriesItem> get() = seen?.let { seen -> posts.filter { it.id !in seen && !it.unavailable } }.orEmpty()
    private val entry: String? get() = posts.firstOrNull { it.id == leftOn }?.id ?: unseen.firstOrNull { it.file != null }?.id

    fun holds(posts: List<SeriesItem>, seen: Set<String>?, open: (String) -> Unit, comesIntoSight: suspend () -> Unit) {
        this.posts = posts
        this.seen = seen
        this.open = open
        this.comesIntoSight = comesIntoSight
    }

    fun reveals(post: String) {
        revealed = RevealedPost(post, (revealed?.serial ?: 0) + 1)
    }

    fun revealDone() {
        revealed = null
    }

    internal val travels: Boolean get() = room.path.size > 1

    internal val aheadOnPath: Boolean get() = room.path.indexOf(this).let { at -> at >= 0 && room.path.drop(at + 1).any { it.hasNew || it.entry != null } }

    internal fun beside(by: Int): FriendPosts? {
        val at = room.path.indexOf(this).takeIf { it >= 0 } ?: return null
        return if (by > 0) room.path.drop(at + 1).firstOrNull { it.entry != null } else room.path.take(at).lastOrNull { it.entry != null }
    }

    internal fun setsOut() {
        room.setsOut(this)
        leftOn = null
    }

    internal fun enter() {
        val post = entry ?: return
        arriving = true
        open(post)
    }

    internal fun left(on: String?) {
        leftOn = on
    }

    internal fun forget() {
        leftOn = null
    }
}

// The path is fixed when a viewer opens: a friend whose posts were just seen stays on it.
@Stable
class PostRound {
    private val friends = mutableStateListOf<FriendPosts>()
    private var order by mutableStateOf<List<String>>(emptyList())

    internal var path by mutableStateOf<List<FriendPosts>>(emptyList())
        private set

    fun ordered(accounts: List<String>) {
        order = accounts
    }

    fun friend(account: String, owner: PostRingEntry) = FriendPosts(account, this, owner).also { owner.posts = it }

    fun joins(friend: FriendPosts) {
        friends += friend
    }

    fun leaves(friend: FriendPosts) {
        friends -= friend
    }

    internal fun setsOut(from: FriendPosts) {
        val after = order.drop(order.indexOf(from.account) + 1)
        val ahead = after.mapNotNull { account -> friends.firstOrNull { it.account == account } }.filter { it.hasNew }
        ahead.forEach { it.forget() }
        path = listOf(from) + ahead
    }
}
