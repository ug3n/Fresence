package app.fresence.ui.rooms

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Rect
import app.fresence.card.geometry.GridKind
import app.fresence.card.media.MediaViewing
import app.fresence.card.tile.SeriesItem
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Stable
internal class TilelessViewer(private val send: (CardEvent) -> Unit, private val markSeen: (SeriesItem) -> Unit, private val frame: () -> Rect) {
    private class Pick(val post: String?, val pending: SeriesItem?, val posts: OwnCardPosts?)

    private class Watch(
        val reveal: MediaReveal?,
        val grid: GridKind?,
        val missing: Boolean,
        val readyItem: SeriesItem?,
        val report: (MediaReveal, WatchMiss?) -> Unit,
    ) {
        val tileless: MediaReveal? get() = reveal.takeIf { grid == null }
    }

    private class OpenedSeries(item: SeriesItem) {
        private val members = hashSetOf(item.id)
        var last = listOf(item)
            private set
        var allGone = false
            private set

        fun pages(offered: List<SeriesItem>, posted: List<SeriesItem>): List<SeriesItem> {
            offered.mapTo(members) { it.id }
            val remaining = posted.filter { it.id in members }
            allGone = remaining.isEmpty()
            if (!allGone) last = remaining
            return last
        }
    }

    private var opened: OpenedSeries? = null
    private val picks = MutableStateFlow<Pick?>(null)
    private val watches = MutableStateFlow<Watch?>(null)
    private var drawn: MediaViewing? = null
    private var viewed: OwnCardPosts? = null

    val markOpened: (SeriesItem) -> Unit = { item ->
        send(CardEvent.ItemShown(item.id))
        markSeen(item)
    }
    val close: () -> Unit = {
        send(CardEvent.ViewerClosed)
        release()
    }

    fun pick(offered: List<SeriesItem>, seen: Set<String>?) {
        val item = offered.firstOrNull { seen != null && it.id !in seen } ?: offered.last()
        send(CardEvent.PillPicked(item.id))
    }

    fun pages(viewing: TilelessPhase.Viewing, offered: List<SeriesItem>, posted: List<SeriesItem>): List<SeriesItem> {
        if (!viewing.paged) {
            opened = null
            return listOf(viewing.item)
        }
        val series = opened ?: OpenedSeries(viewing.item).also { opened = it }
        return series.pages(offered, posted)
    }

    fun picked(post: String?, pending: SeriesItem?, posts: OwnCardPosts?, viewing: MediaViewing?) {
        drawn = viewing
        if (opened?.allGone == true) viewing?.postsGone()
        picks.value = Pick(post, pending, posts)
    }

    fun watching(reveal: MediaReveal?, grid: GridKind?, missing: Boolean, readyItem: SeriesItem?, report: (MediaReveal, WatchMiss?) -> Unit) {
        watches.value = Watch(reveal, grid, missing, readyItem, report)
    }

    suspend fun run() {
        try {
            follow()
        } finally {
            release()
        }
    }

    private suspend fun follow(): Unit = coroutineScope {
        val watched = watches.filterNotNull()
        launch {
            picks.filterNotNull().distinctUntilChangedBy { Triple(it.post, it.pending?.file, it.pending?.unavailable) }.collectLatest(::openPicked)
        }
        launch { watched.distinctUntilChangedBy { it.reveal?.serial to it.missing }.collectLatest(::answer) }
        launch { watched.distinctUntilChangedBy { it.tileless?.serial to it.readyItem?.file }.collectLatest(::openWatched) }
    }

    private fun openPicked(pick: Pick) {
        val pending = pick.pending
        when {
            pick.post == null -> Unit
            pending == null || pending.unavailable -> send(CardEvent.PillDropped)
            pending.file != null -> {
                send(CardEvent.PillOpened(pending))
                viewed = pick.posts
                val shown = { opened?.last.orEmpty().mapTo(HashSet()) { it.id } }
                viewed?.viewOnCard(pending.id, CardViewer(shown, close = { drawn?.close() }))
            }
        }
    }

    private fun release() {
        opened = null
        viewed?.closeViewer()
        viewed = null
    }

    private fun answer(watch: Watch) {
        val reveal = watch.reveal ?: return
        when {
            watch.missing -> watch.report(reveal, WatchMiss.UNAVAILABLE)
            watch.grid == GridKind.DETAIL -> send(CardEvent.Toggle(true))
        }
    }

    private suspend fun openWatched(watch: Watch) {
        val reveal = watch.tileless ?: return
        val item = watch.readyItem ?: return
        snapshotFlow(frame).first { !it.isEmpty }
        send(CardEvent.RevealOpened(item))
        watches.value?.report?.invoke(reveal, null)
    }
}
