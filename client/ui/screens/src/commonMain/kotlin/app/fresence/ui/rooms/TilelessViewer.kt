package app.fresence.ui.rooms

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.DpSize
import app.fresence.card.geometry.GridKind
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.Registers
import app.fresence.card.media.rememberMediaViewing
import app.fresence.card.media.unfold.CardMediaPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileSeries
import app.fresence.card.tile.postId
import app.fresence.model.ResolvedElement
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.StatePart
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class ViewedCard(
    val account: String,
    val offered: List<SeriesItem>,
    val posts: List<SeriesItem>,
    val seen: Set<String>?,
    val series: TileSeries,
    val place: CardMediaPlace?,
    val own: OwnCardPosts?,
)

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
    var viewing by mutableStateOf<MediaViewing?>(null)
        private set
    private var viewed: OwnCardPosts? = null

    val markOpened: (SeriesItem) -> Unit = { item ->
        send(CardEvent.ItemShown(item.id))
        markSeen(item)
    }
    val close: () -> Unit = {
        send(CardEvent.ViewerClosed)
        release()
    }

    // Reads the card only while a post is picked or open, so a card that changes at rest runs nothing here.
    @Composable
    fun Views(phase: () -> CardPhase, card: () -> ViewedCard) {
        val tileless by remember(phase) { derivedStateOf { phase().tileless } }
        val drawn = (tileless as? TilelessPhase.Viewing)?.let { rememberViewing(it, card()) }
        viewing = drawn
        drawn?.Registers()
        val picked = tileless.picked
        val pick = if (picked == null) Pick(null, null, null) else Pick(picked, card().posts.firstOrNull { it.id == picked }, card().own)
        SideEffect {
            if (opened?.allGone == true) drawn?.postsGone()
            picks.value = pick
        }
    }

    @Composable
    private fun rememberViewing(phase: TilelessPhase.Viewing, card: ViewedCard): MediaViewing? {
        val marks = LocalFrameMarks.current
        DisposableEffect(marks, phase.shown) {
            marks.state(StatePart.VIEWER, "${card.account}/${phase.shown}")
            onDispose { marks.state(StatePart.VIEWER, null) }
        }
        val paged = pages(phase, card.offered, card.posts)
        val series = TileSeries(
            paged,
            card.seen ?: paged.mapTo(HashSet()) { it.id },
            own = card.series.own,
            onOpened = markOpened,
            onShare = card.series.onShare,
            ownActions = card.series.ownActions.takeIf { phase.paged },
            owner = card.series.owner,
            place = card.place,
        )
        return rememberMediaViewing(series, phase.item.id, ThumbPicture, close)
    }

    private fun pages(viewing: TilelessPhase.Viewing, offered: List<SeriesItem>, posted: List<SeriesItem>): List<SeriesItem> {
        if (!viewing.paged) {
            opened = null
            return listOf(viewing.item)
        }
        val series = opened ?: OpenedSeries(viewing.item).also { opened = it }
        return series.pages(offered, posted)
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
                viewed?.viewOnCard(pending.id, CardViewer(shown, close = { viewing?.close() }))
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

private val ThumbPicture = DpSize(ThumbSize - ThumbRing * 2, ThumbSize - ThumbRing * 2)

internal fun TilelessPhase.postOutside(posts: List<ResolvedElement>, revealed: String?): String? =
    (view?.id ?: revealed ?: picked)?.takeIf { id -> posts.none { it.postId == id } }
