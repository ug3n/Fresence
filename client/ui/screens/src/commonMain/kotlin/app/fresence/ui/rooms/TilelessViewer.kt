package app.fresence.ui.rooms

import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.fresence.card.geometry.GridKind
import app.fresence.card.media.MediaViewing
import app.fresence.card.tile.SeriesItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Stable
internal class TilelessViewer(
    private val send: (CardEvent) -> Unit,
    private val markSeen: (SeriesItem) -> Unit,
    private val frame: () -> Rect,
    private val origin: (card: Rect) -> Offset,
) {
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

    fun pages(viewing: TilelessPhase.Viewing, offered: List<SeriesItem>): List<SeriesItem> =
        offered.takeIf { viewing.paged && it.any { post -> post.id == viewing.item.id } } ?: listOf(viewing.item)

    fun picked(post: String?, pending: SeriesItem?, posts: OwnCardPosts?, viewing: MediaViewing?) {
        drawn = viewing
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
                send(CardEvent.PillOpened(pending, origin(frame())))
                viewed = pick.posts
                viewed?.viewOnCard(pending.id) { drawn?.close() }
            }
        }
    }

    private fun release() {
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
        val placed = snapshotFlow(frame).first { !it.isEmpty }
        send(CardEvent.RevealOpened(item, origin(placed)))
        watches.value?.report?.invoke(reveal, null)
    }
}
