package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.floor

internal data class ViewerPage(val site: TileSite, val item: SeriesItem, val gone: Boolean = false) {
    val key: String get() = "${site.account}/${item.id}"
}

@Stable
internal class ViewerPath(private val room: PostRound, from: FriendPosts, opened: ViewedSeries) {
    private val accounts = room.pathFrom(from)
    private val sites = HashMap<String, TileSite>()
    private val openedSize = opened.size
    private var askedFor: String? = null

    var pages by mutableStateOf(emptyList<ViewerPage>())
        private set

    val items: List<SeriesItem> by derivedStateOf { pages.map { it.item } }
    val friends: List<TileSite> by derivedStateOf { pages.map { it.site }.distinct() }
    private val posts by derivedStateOf { pages.groupBy({ it.site }, { it.item }) }

    init {
        val start = TileSite(from.account, onPath = true, opensPath = true)
        start.viewed = opened
        start.owner = from.owner
        sites[from.account] = start
        val shown = opened.series.itemAt(opened.opened, opened.opened)
        pages = live(series()).keeping(ViewerPage(start, shown), opened.series.items)
    }

    fun siteOf(friend: FriendPosts?): TileSite? = friend?.let { sites[it.account] }

    fun siteWith(id: String?): TileSite? = pages.firstOrNull { it.item.id == id }?.site

    fun postsOf(site: TileSite): List<SeriesItem> = posts[site].orEmpty()

    fun firstPageOf(site: TileSite): Int = pages.indexOfFirst { it.site === site }.coerceAtLeast(0)

    // Counted across laps, so a move from the last friend to the first goes one friend on.
    fun friendAt(position: Float): Float {
        if (friends.size < 2) return 0f
        val page = floor(position).toInt()
        val from = friendOn(page)
        return from + (friendOn(page + 1) - from) * (position - page)
    }

    private fun friendOn(page: Int): Float {
        val loop = PageLoop(pages.size)
        val site = pages.getOrNull(loop.index(page))?.site ?: return 0f
        return (loop.lap(page) * friends.size + friends.indexOf(site)).toFloat()
    }

    suspend fun follows(viewer: MediaViewerState): Unit = coroutineScope {
        launch { snapshotFlow { series() to viewer.moving }.collect { (series, moving) -> takes(series, moving, viewer) } }
        snapshotFlow { viewer.shownPage?.takeIf { viewer.showing && it.site.viewed?.hosted != true } }.collect { page ->
            if (page != null) opensTileOf(viewer, page)
        }
    }

    private fun series(): List<Pair<FriendPosts, TileSeries>> = accounts.mapNotNull(room::friendOf).map { it to it.series }

    private fun live(series: List<Pair<FriendPosts, TileSeries>>): List<ViewerPage> = series.flatMap { (friend, posted) ->
        val site = sites.getOrPut(friend.account) {
            TileSite(friend.account, onPath = true).also { it.viewed = ViewedSeries(posted, posted.items.firstOrNull()?.id.orEmpty(), openedSize) }
        }
        site.owner = friend.owner
        site.viewed?.follow(friend)
        posted.items.map { ViewerPage(site, it) }
    }

    private fun takes(series: List<Pair<FriendPosts, TileSeries>>, moving: Boolean, viewer: MediaViewerState) {
        val live = live(series)
        if (moving) {
            val now = live.associateBy { it.key }
            pages = pages.map { held -> now[held.key] ?: held.copy(gone = true) }
            return
        }
        val shown = viewer.shownPage ?: return
        val stood = viewer.lapAndIndex()
        val ownLeft = live.none { it.key == shown.key } && shown.site.viewed?.series?.ownActions != null
        val successor = if (ownLeft) live.successorOf(shown) else null
        pages = if (successor != null) live else live.keeping(shown, postsOf(shown.site))
        viewer.standsOn(successor?.key ?: shown.key, stood)
        if (ownLeft && successor == null) viewer.showFullScreen(false)
    }

    private fun List<ViewerPage>.successorOf(deleted: ViewerPage): ViewerPage? {
        val place = postsOf(deleted.site).indexOfFirst { it.id == deleted.item.id }
        val left = filter { it.site === deleted.site }
        return left.getOrNull(place.coerceIn(0, left.lastIndex.coerceAtLeast(0)))
    }

    private fun List<ViewerPage>.keeping(shown: ViewerPage, beside: List<SeriesItem>): List<ViewerPage> {
        if (any { it.key == shown.key }) return this
        val held = if (pages.isEmpty() && none { it.site === shown.site }) beside.map { ViewerPage(shown.site, it) } else listOf(shown.copy(gone = true))
        val before = pages.takeWhile { it.key != shown.key }.mapTo(HashSet()) { it.key }
        val order = accounts.indexOf(shown.site.account)
        val at = indexOfLast { it.key in before || accounts.indexOf(it.site.account) < order } + 1
        return take(at) + held + drop(at)
    }

    private fun opensTileOf(viewer: MediaViewerState, page: ViewerPage) {
        if (askedFor == page.key || page.item.file == null) return
        val friend = page.site.account?.let(room::friendOf)?.takeIf { it.series.items.any { posted -> posted.id == page.item.id } } ?: return
        askedFor = page.key
        friend.opens(viewer, page.item.id)
    }
}
