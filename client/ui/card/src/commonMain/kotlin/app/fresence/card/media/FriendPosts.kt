package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.TileSeries

class RevealedPost(val id: String, val serial: Int)

@Stable
class FriendPosts internal constructor(val account: String, private val room: PostRound, val owner: PostRingEntry) {
    var series by mutableStateOf(TileSeries(emptyList(), emptySet()))
        private set
    private var open: (String) -> Unit = {}

    var revealed by mutableStateOf<RevealedPost?>(null)
        private set

    private var openedBy by mutableStateOf<MediaViewerState?>(null)
    internal val viewer: MediaViewerState? get() = openedBy?.takeIf { it.fullscreen }

    fun holds(series: TileSeries, open: (String) -> Unit) {
        this.series = series
        this.open = open
    }

    fun reveals(post: String) {
        revealed = RevealedPost(post, (revealed?.serial ?: 0) + 1)
    }

    fun revealDone() {
        revealed = null
    }

    internal fun opens(viewer: MediaViewerState, post: String) {
        openedBy = viewer
        open(post)
    }

    internal fun path(opened: ViewedSeries) = ViewerPath(room, this, opened)
}

@Stable
class PostRound {
    private val friends = mutableStateListOf<FriendPosts>()
    private var order by mutableStateOf<List<String>>(emptyList())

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

    internal fun friendOf(account: String): FriendPosts? = friends.firstOrNull { it.account == account }

    internal fun pathFrom(friend: FriendPosts): List<String> = if (friend.account in order) order else listOf(friend.account) + order
}
